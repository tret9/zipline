package app.cash.zipline

import app.cash.zipline.internal.bridge.CallChannel
import app.cash.zipline.internal.bridge.INBOUND_CHANNEL_NAME
import app.cash.zipline.internal.bridge.OUTBOUND_CHANNEL_NAME
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Test

private const val DIRECT_CHANNEL = "app_cash_redwood_directSendChanges"

/** Records every change; can be told to throw from any of its callbacks. */
private open class StashTestChangeSink : DirectChangeSink {
  val events = mutableListOf<String>()
  var throwOnCreate: String? = null

  override fun createCreate(id: Int, tag: Int) {
    events += "create($id,$tag)"
    throwOnCreate?.let { if ("create($id,$tag)" == it) throw IllegalStateException("sink refused create($id,$tag)") }
  }

  override fun createPropertyChange(id: Int, widgetTag: Int, propertyTag: Int, value: JsonElement) {
    events += "property($id,$widgetTag,$propertyTag,$value)"
  }

  override fun createModifierChange(id: Int, elements: List<Pair<Int, JsonElement>>) {
    events += "modifier($id,$elements)"
  }

  override fun createAdd(id: Int, childrenTag: Int, childId: Int, index: Int) {
    events += "add($id,$childrenTag,$childId,$index)"
  }

  override fun createRemove(id: Int, childrenTag: Int, index: Int, detach: Boolean) {
    events += "remove($id,$childrenTag,$index,$detach)"
  }

  override fun createMove(id: Int, childrenTag: Int, fromIndex: Int, toIndex: Int, count: Int) {
    events += "move($id,$childrenTag,$fromIndex,$toIndex,$count)"
  }

  override fun createBridgeChange(id: Int, wrapped: Any?) {
    events += "bridge($id,$wrapped)"
  }

  override fun setRemoveDetach(index: Int) {
    events += "detach($index)"
  }

  override fun sendBatch() {
    events += "sendBatch"
  }

  override fun sendChanges() {
    events += "sendChanges"
  }
}

private class NoopCallChannel : CallChannel {
  override fun call(callJson: String): String = ""
  override fun disconnect(instanceName: String): Boolean = true
}

private class ThrowingCallChannel(private val failure: Throwable) : CallChannel {
  override fun call(callJson: String): String = throw failure
  override fun disconnect(instanceName: String): Boolean = throw failure
}

/**
 * The stashed host throwable is scoped to one turn. A host callback that re-enters the engine
 * synchronously gets a turn of its own: its failures cannot reach the outer turn, and the outer
 * turn still reports its own throwable once it has unwound.
 *
 * Run with `JAVA_TOOL_OPTIONS=-Xcheck:jni` so a JNI call made on top of a pending exception is
 * reported instead of silently tolerated.
 */
class JniStashTurnGuardTest {
  private val engine = JsEngine.create()

  @After fun tearDown() {
    engine.close()
  }

  private fun installDirectSink(): StashTestChangeSink {
    val sink = StashTestChangeSink()
    engine.directChangeSink = sink
    engine.initDirectChangesChannel()
    return sink
  }

  // --- Re-entrant turns -------------------------------------------------------------------------

  /**
   * The outer turn swallows a direct-bridge failure, so a throwable is stashed while guest code
   * keeps running. A host callback then re-enters the engine, where guest code throws a pure
   * JavaScript error. The inner caller must see its own error, not the outer turn's throwable.
   */
  @Test
  fun reentrantTurnDoesNotMisdeliverOuterSwallowedFailure() {
    installDirectSink()
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.__innerThrows = function() {
        throw new Error('inner pure JS failure');
      };
      """.trimIndent(),
    )

    var innerError: Throwable? = null
    val inbound = object : CallChannel {
      override fun call(callJson: String): String {
        // The host callback runs inside a turn that has already swallowed a direct-bridge failure;
        // re-entering the engine must not hand that throwable to this inner call.
        innerError = assertFailsWith<JsException> { engine.evaluate("globalThis.__innerThrows()") }
        return "ok"
      }

      override fun disconnect(instanceName: String): Boolean = true
    }
    engine.initOutboundChannel(inbound)
    engine.evaluate(
      """
      class NotBridged {}
      try {
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(1, new NotBridged());
        direct.finishChanges();
      } catch (e) {
        // swallowed on purpose: the throwable stays stashed for the rest of this turn
      }
      globalThis.$OUTBOUND_CHANNEL_NAME.call('{}');
      """.trimIndent(),
    )

    val e = innerError!!
    assertTrue("inner pure JS failure" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("NotBridged" !in (e.message ?: ""), "outer throwable leaked: ${e.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  /**
   * A host callback in an outer turn throws a Java throwable that goes uncaught, and a guest
   * `finally` block re-enters the engine before the error unwinds. The inner turn's own swallow
   * must be released when it returns, and the outer throwable must still be reported verbatim.
   */
  @Test
  fun reentryFromFinallyPreservesOuterHostFailure() {
    installDirectSink()
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.__innerSwallow = function() {
        try {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(2, new NotBridged());
          direct.finishChanges();
        } catch (e) {
          // swallowed on purpose: the outer throwable is still stashed for this turn
        }
        return 'inner';
      };
      """.trimIndent(),
    )

    val inbound = object : CallChannel {
      override fun call(callJson: String): String {
        assertEquals("inner", engine.evaluate("globalThis.__innerSwallow()"))
        return "ok"
      }

      override fun disconnect(instanceName: String): Boolean = true
    }
    engine.initOutboundChannel(inbound)

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.evaluate(
        """
        class NotBridged {}
        try {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
        } finally {
          globalThis.$OUTBOUND_CHANNEL_NAME.call('{}');
        }
        """.trimIndent(),
      )
    }
    assertTrue("NotBridged" in (e.message ?: ""), "message was: ${e.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  // --- Entry points -----------------------------------------------------------------------------

  @Test
  fun warmUpModuleSurfacesStashedFailureVerbatim() {
    installDirectSink()
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.require = function(id) { return globalThis.app_cash_zipline_idToExports[id]; };
      globalThis.app_cash_zipline_idToExports = {
        'warmup.js': {
          __bridgeWarmUpHost2Js: function() {
            const direct = globalThis.$DIRECT_CHANNEL;
            direct.appendBridgeChange(1, new NotBridged());
            direct.finishChanges();
          }
        }
      };
      """.trimIndent(),
    )

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.warmUpModule("warmup.js", "__bridgeWarmUpHost2Js")
    }
    assertTrue("NotBridged" in (e.message ?: ""), "message was: ${e.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun propertyAccessorSurfaceStashedFailureVerbatim() {
    installDirectSink()
    engine.evaluate(
      """
      class NotBridged {}
      Object.defineProperty(globalThis, '__trappedGetter', {
        configurable: true,
        get: function() {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
        },
      });
      Object.defineProperty(globalThis, '__trappedSetter', {
        configurable: true,
        get: function() { return undefined; },
        set: function() {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
        },
      });
      """.trimIndent(),
    )

    val getterError = assertFailsWith<ZiplineApiMismatchException> {
      engine.getGlobalProperty("__trappedGetter")
    }
    assertTrue("NotBridged" in (getterError.message ?: ""), "message was: ${getterError.message}")

    val setterError = assertFailsWith<ZiplineApiMismatchException> {
      engine.setGlobalProperty("__trappedSetter", "value")
    }
    assertTrue("NotBridged" in (setterError.message ?: ""), "message was: ${setterError.message}")

    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun guestJsErrorInPropertyAccessorsDoesNotTerminateHost() {
    engine.evaluate(
      """
      Object.defineProperty(globalThis, '__throwingGetter', {
        configurable: true,
        get: function() { throw new Error('getter refused'); },
      });
      Object.defineProperty(globalThis, '__throwingSetter', {
        configurable: true,
        get: function() { return undefined; },
        set: function() { throw new Error('setter refused'); },
      });
      """.trimIndent(),
    )

    val getterError = assertFailsWith<IllegalStateException> {
      engine.getGlobalProperty("__throwingGetter")
    }
    assertTrue("getter refused" in getterError.message!!, "message was: ${getterError.message}")

    val setterError = assertFailsWith<IllegalStateException> {
      engine.setGlobalProperty("__throwingSetter", "value")
    }
    assertTrue("setter refused" in setterError.message!!, "message was: ${setterError.message}")

    // Clearing a property is a write of `undefined`, so a getter-only property refuses it. Whether
    // it throws or not, the host must survive and the engine must stay usable.
    try {
      engine.deleteGlobalProperty("__throwingGetter")
    } catch (expected: Exception) {
      assertTrue(
        "getter refused" in (expected.message ?: "") || "only a getter" in (expected.message ?: ""),
        "message was: ${expected.message}",
      )
    }

    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun hasGlobalFunctionSurfacesStashedFailure() {
    installDirectSink()
    engine.evaluate(
      """
      class NotBridged {}
      Object.defineProperty(globalThis, '__stashProbe', {
        configurable: true,
        get: function() {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
        },
      });
      """.trimIndent(),
    )

    val stashed = assertFailsWith<ZiplineApiMismatchException> {
      engine.hasGlobalFunction("__stashProbe")
    }
    assertTrue("NotBridged" in (stashed.message ?: ""), "message was: ${stashed.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun channelEntriesSurfaceStashedFailure() {
    installDirectSink()
    engine.evaluate(
      """
      class NotBridged {}
      Object.defineProperty(globalThis, '$INBOUND_CHANNEL_NAME', {
        configurable: true,
        get: function() {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
        },
      });
      """.trimIndent(),
    )

    val inboundError = assertFailsWith<ZiplineApiMismatchException> {
      engine.getInboundChannel()
    }
    assertTrue("NotBridged" in (inboundError.message ?: ""), "message was: ${inboundError.message}")

    // setOutboundCallChannel writes globalThis[OUTBOUND_CHANNEL_NAME], whose guest setter throws.
    engine.evaluate(
      """
      class NotBridged {}
      Object.defineProperty(globalThis, '$OUTBOUND_CHANNEL_NAME', {
        configurable: true,
        get: function() { return undefined; },
        set: function() {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
        },
      });
      """.trimIndent(),
    )
    val outboundError = assertFailsWith<ZiplineApiMismatchException> {
      engine.initOutboundChannel(NoopCallChannel())
    }
    assertTrue("NotBridged" in (outboundError.message ?: ""), "message was: ${outboundError.message}")

    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun initDirectChangesChannelSurfacesGuestJsError() {
    engine.evaluate(
      """
      Object.defineProperty(globalThis, '$DIRECT_CHANNEL', {
        configurable: true,
        get: function() { return undefined; },
        set: function() { throw new Error('direct setter refused'); },
      });
      """.trimIndent(),
    )
    engine.directChangeSink = StashTestChangeSink()

    val e = assertFailsWith<JsException> { engine.initDirectChangesChannel() }
    assertTrue("direct setter refused" in (e.message ?: ""), "message was: ${e.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun setupAndDrainEntriesLogAndClearWithoutThrowing() {
    // `installModuleLoader` and `bridgeInitAll` publish globals a guest may have trapped. Both
    // return void and neither caller has a failure path, so they must neither throw nor leave an
    // exception pending.
    engine.evaluate(
      """
      Object.defineProperty(globalThis, 'require', {
        configurable: true,
        get: function() { return undefined; },
        set: function() { throw new Error('require setter refused'); },
      });
      Object.defineProperty(globalThis, '__bridgeRegister', {
        configurable: true,
        get: function() { return undefined; },
        set: function() { throw new Error('bridgeRegister setter refused'); },
      });
      """.trimIndent(),
    )
    engine.installModuleLoader()
    engine.bridgeInitAll()
    val e = assertFailsWith<JsException> { engine.evaluate("notDefinedAnywhere()") }
    assertTrue("notDefinedAnywhere" in (e.message ?: ""), "message was: ${e.message}")

    assertEquals("alive", engine.evaluate("'alive'"))
    engine.cdpDrainTasks()
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun swallowedStashInPropertyAccessorDoesNotLeak() {
    installDirectSink()
    engine.evaluate(
      """
      class NotBridged {}
      Object.defineProperty(globalThis, '__swallowOnRead', {
        configurable: true,
        get: function() {
          try {
            const direct = globalThis.$DIRECT_CHANNEL;
            direct.appendBridgeChange(1, new NotBridged());
            direct.finishChanges();
          } catch (e) {
            // swallowed on purpose
          }
          return 'swallowed';
        },
      });
      """.trimIndent(),
    )
    assertEquals("swallowed", engine.getGlobalProperty("__swallowOnRead"))

    val e = assertFailsWith<JsException> { engine.evaluate("notDefinedAnywhere()") }
    assertTrue("notDefinedAnywhere" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("NotBridged" !in (e.message ?: ""), "leaked earlier error: ${e.message}")
  }

  // --- Same-turn replacement of a swallowed host throwable -------------------------------------

  /**
   * The guest catches a host throwable and then throws a new JS error. That new error is what the
   * caller must see, not the swallowed host throwable; the identity marker on the JS error object
   * tells the boundary the stashed throwable is no longer the one unwinding.
   */
  @Test
  fun handlerThrowsNewJsErrorInsteadOfSwallowedHostFailure() {
    engine.initOutboundChannel(ThrowingCallChannel(IllegalArgumentException("host boom")))

    val e = assertFailsWith<JsException> {
      engine.evaluate(
        """
        try {
          globalThis.$OUTBOUND_CHANNEL_NAME.call('{}');
        } catch (e) {
          throw new Error('js followup');
        }
        """.trimIndent(),
      )
    }
    assertTrue("js followup" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("host boom" !in (e.message ?: ""), "stale host failure leaked: ${e.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun handlerRethrowingCaughtHostFailurePreservesHostThrowable() {
    engine.initOutboundChannel(ThrowingCallChannel(IllegalArgumentException("host boom")))

    val e = assertFailsWith<IllegalArgumentException> {
      engine.evaluate(
        """
        try {
          globalThis.$OUTBOUND_CHANNEL_NAME.call('{}');
        } catch (e) {
          throw e;
        }
        """.trimIndent(),
      )
    }
    assertEquals("host boom", e.message)
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  /**
   * Same turn, no handler rethrow: the guest swallows the host failure, then an unrelated pure-JS
   * error escapes to the boundary. The JS error wins over the swallowed stash.
   */
  @Test
  fun laterJsErrorInSameTurnAfterSwallowedHostFailureSurfacesItsOwnMessage() {
    installDirectSink()

    val e = assertFailsWith<JsException> {
      engine.evaluate(
        """
        class NotBridged {}
        function swallowHost() {
          try {
            const direct = globalThis.$DIRECT_CHANNEL;
            direct.appendBridgeChange(1, new NotBridged());
            direct.finishChanges();
          } catch (e) {
            // swallowed on purpose
          }
        }
        swallowHost();
        throw new Error('later pure js error');
        """.trimIndent(),
      )
    }
    assertTrue("later pure js error" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("NotBridged" !in (e.message ?: ""), "stale host failure leaked: ${e.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun warmUpModuleHandlerThrowingJsErrorWinsOverSwallowedHostFailure() {
    engine.initOutboundChannel(ThrowingCallChannel(IllegalArgumentException("host boom")))
    engine.evaluate(
      """
      globalThis.require = function(id) { return globalThis.app_cash_zipline_idToExports[id]; };
      globalThis.app_cash_zipline_idToExports = {
        'warmup-handler.js': {
          __bridgeWarmUpHost2Js: function() {
            try {
              globalThis.$OUTBOUND_CHANNEL_NAME.call('{}');
            } catch (e) {
              throw new Error('warmup handler error');
            }
          }
        }
      };
      """.trimIndent(),
    )

    val e = assertFailsWith<IllegalStateException> {
      engine.warmUpModule("warmup-handler.js", "__bridgeWarmUpHost2Js")
    }
    assertTrue("warmup handler error" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("host boom" !in (e.message ?: ""), "stale host failure leaked: ${e.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun propertyAccessorHandlerThrowingJsErrorWinsOverSwallowedHostFailure() {
    engine.initOutboundChannel(ThrowingCallChannel(IllegalArgumentException("host boom")))
    engine.evaluate(
      """
      Object.defineProperty(globalThis, '__handlerThrows', {
        configurable: true,
        get: function() {
          try {
            globalThis.$OUTBOUND_CHANNEL_NAME.call('{}');
          } catch (e) {
            throw new Error('getter followup');
          }
        },
      });
      """.trimIndent(),
    )

    val e = assertFailsWith<IllegalStateException> {
      engine.getGlobalProperty("__handlerThrows")
    }
    assertTrue("getter followup" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("host boom" !in (e.message ?: ""), "stale host failure leaked: ${e.message}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }
}
