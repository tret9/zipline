/*
 * Runtime checks for the use-time diagnostics a generated JNI bridge reports when the runtime host
 * class does not match the class the bridge was compiled against.
 *
 * The converters live in `stale_bridge_fixture.cpp`, a hand-written bridge file whose load-time
 * lookups ask for members the real runtime classes do not declare, so each test drives one
 * missing-class or missing-member path through the production decode and conversion dispatch.
 */
package app.cash.zipline.bridge.test

import app.cash.zipline.JsEngine
import app.cash.zipline.ZiplineApiMismatchException
import app.cash.zipline.internal.initModuleLoader
import app.cash.zipline.internal.loadJsModule
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StaleBridgeDiagnosticsTest {
  private lateinit var jsEngine: JsEngine

  @BeforeTest
  fun setUp() {
    jsEngine = JsEngine.create()
    val soPath = System.getProperty("bridgeTestSoPath")
    check(soPath != null) { "bridgeTestSoPath system property is missing (linkBridgeSo must run first)" }
    System.load(soPath)
    initModuleLoader(jsEngine)
    for ((id, base64) in GeneratedGuest.modules) {
      loadJsModule(jsEngine, id, decodeGuestModule(base64))
    }
    // The guest owns the entry point a host object crosses through; see TestHost2Js.jvm.kt.
    jsEngine.evaluateForBridge(
      "globalThis.echoHostValue = function (v) { " +
        "return require('./zipline-root-zipline-bridge-kotlin-plugin-tests.js')" +
        ".app.cash.zipline.bridge.test.echoHostValue(v); }; 0",
      "stale_bridge_globals.js",
    )
  }

  @AfterTest
  fun tearDown() {
    jsEngine.close()
  }

  /**
   * Decode a JS value into the host through the bridge converter the fixture registers for [fq].
   *
   * The value is an instance of a class registered under [fq], so it inherits the `bridge_dispatch`
   * the host attached to that class's prototype; handing it back out of `evaluateForBridge` runs
   * the same `ContextJni::toJavaObject` dispatch a bridged guest object takes.
   */
  private fun decodeGuestValue(fq: String, script: String): Any? {
    return jsEngine.evaluateForBridge(
      "class StaleValue { constructor(props) { Object.assign(this, props); } }; " +
        "__bridgeRegister('$fq', StaleValue); " +
        "globalThis.__staleGuestValue = new StaleValue($script); " +
        "globalThis.__staleGuestValue",
      "stale_bridge_decode.js",
    )
  }

  @Test
  fun missingClassReportsTheClassAsMissing() {
    val e = assertFailsWith<ZiplineApiMismatchException> {
      decodeGuestValue("test.stale.MissingClass", "{}")
    }
    assertEquals(
      "host bridge: test.stale.MissingClass failed to initialize; the JVM class is missing",
      e.message,
    )
  }

  @Test
  fun missingConstructorNamesTheConstructorSignature() {
    val e = assertFailsWith<ZiplineApiMismatchException> {
      decodeGuestValue("test.stale.MissingCtor", "{}")
    }
    assertEquals(
      "host bridge: the JVM class app.cash.zipline.bridge.test.BridgedData has no member " +
        "'<init>(Ljava/lang/Thread;)V'; the compiled bridge and the host class are out of sync",
      e.message,
    )
  }

  @Test
  fun missingOuterClassNamesTheOuterClass() {
    val e = assertFailsWith<ZiplineApiMismatchException> {
      decodeGuestValue("test.stale.MissingOuter\$Companion", "{}")
    }
    assertEquals(
      "host bridge: test.stale.MissingOuter failed to initialize; the JVM class is missing",
      e.message,
    )
  }

  @Test
  fun missingMaskedConstructorFailsOnlyWhenADefaultIsTaken() {
    // All four parameters supplied: the full constructor decodes the value, no synthetic
    // default-mask constructor is needed.
    val decoded = decodeGuestValue(
      "test.stale.MissingMaskedCtor",
      "{ id: 7, name: \"seven\", active: true, ratio: 1.5 }",
    )
    assertEquals(BridgedData(id = 7, name = "seven", active = true, ratio = 1.5), decoded)

    // The defaulted parameter omitted: the mask bit selects the synthetic constructor, which the
    // runtime class does not declare.
    val e = assertFailsWith<ZiplineApiMismatchException> {
      decodeGuestValue("test.stale.MissingMaskedCtor", "{ id: 7, name: \"seven\", active: true }")
    }
    assertEquals(
      "host bridge: the JVM class app.cash.zipline.bridge.test.BridgedData has no member " +
        "'<init>(ILjava/lang/String;ZDILkotlin/jvm/internal/DefaultConstructorMarker;)V'; " +
        "the compiled bridge and the host class are out of sync",
      e.message,
    )
  }

  @Test
  fun missingHost2JsFieldNamesTheClassAndTheField() {
    val e = assertFailsWith<IllegalStateException> {
      jsEngine.callGuestFunction("echoHostValue", listOf(StaleHost2JsMissingField()))
    }
    assertEquals(
      "host2js: the host class app.cash.zipline.bridge.test.BridgedData has no field 'missing:I'; " +
        "the compiled bridge and the host class are out of sync",
      e.message,
    )
  }

  @Test
  fun missingUnboxImplIsReportedWithoutCrashing() {
    val e = assertFailsWith<IllegalStateException> {
      jsEngine.callGuestFunction("echoHostValue", listOf(StaleHost2JsMissingUnbox()))
    }
    assertTrue(
      (e.message ?: "").contains("app.cash.zipline.bridge.test.BridgedInline"),
      "was: " + e.message,
    )
    assertTrue((e.message ?: "").contains("'unbox-impl()D'"), "was: " + e.message)
    assertEquals(
      "host2js: the host class app.cash.zipline.bridge.test.BridgedInline has no member " +
        "'unbox-impl()D'; the compiled bridge and the host class are out of sync",
      e.message,
    )
  }
}
