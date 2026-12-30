package app.cash.zipline

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Test

private const val DIRECT_CHANNEL = "app_cash_redwood_directSendChanges"

/** A [DirectChangeSink] that records every change and can throw on demand. */
private open class RecordingDirectChangeSink : DirectChangeSink {
  val events = mutableListOf<String>()
  var throwOnCreate: String? = null
  var throwOnSendChanges: Throwable? = null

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
    throwOnSendChanges?.let { throw it }
  }
}

class DirectBridgeFailureTest {
  private val engine = JsEngine.create()

  private fun installSink(sink: DirectChangeSink) {
    engine.directChangeSink = sink
    engine.initDirectChangesChannel()
  }

  @Test
  fun unbridgedBridgeChangePayloadFailsLoudly() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.evaluate(
        """
        class NotBridged {}
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(7, new NotBridged());
        direct.finishChanges();
        """.trimIndent(),
      )
    }
    assertTrue("NotBridged" in e.message!!, "message was: ${e.message}")
    assertTrue("no converter registered" in e.message!!, "message was: ${e.message}")
    assertTrue(sink.events.isEmpty(), "events were: ${sink.events}")
  }

  @Test
  fun bridgeChangeWithMissingDispatchMetadataFailsLoudly() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(7, { notBridged: true });
        direct.finishChanges();
        """.trimIndent(),
      )
    }
    assertTrue("BridgeChange payload is not a bridged object" in e.message!!, "message was: ${e.message}")
  }

  @Test
  fun sinkDeliveryExceptionAbortsTurnAndSkipsTruncatedBatch() {
    val sink = RecordingDirectChangeSink()
    sink.throwOnCreate = "create(2,2)"
    installSink(sink)

    val e = assertFailsWith<IllegalStateException> {
      engine.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendCreate(1, 1);
        direct.appendCreate(2, 2);
        direct.appendCreate(3, 3);
        direct.finishChanges();
        globalThis.__afterFailure = true;
        """.trimIndent(),
      )
    }
    assertEquals("sink refused create(2,2)", e.message)
    // The truncated batch was never sent, and guest code after the flush never ran.
    assertEquals(listOf("create(1,1)", "create(2,2)"), sink.events)
    assertEquals(null, engine.evaluate("globalThis.__afterFailure"))
    // The engine still works after the failure.
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @Test
  fun sinkSendChangesExceptionPropagatesVerbatim() {
    val sink = RecordingDirectChangeSink()
    sink.throwOnSendChanges = IllegalArgumentException("sink send failed")
    installSink(sink)

    val e = assertFailsWith<IllegalArgumentException> {
      engine.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendCreate(1, 1);
        direct.finishChanges();
        """.trimIndent(),
      )
    }
    assertEquals("sink send failed", e.message)
  }

  @Test
  fun midBatchOverflowFailureUnwindsJavaScriptImmediately() {
    val sink = RecordingDirectChangeSink()
    sink.throwOnCreate = "create(1000,1000)"
    installSink(sink)

    val e = assertFailsWith<IllegalStateException> {
      engine.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        globalThis.__afterOverflow = false;
        for (let i = 0; i < 2049; i++) {
          direct.appendCreate(i, i);
        }
        globalThis.__afterOverflow = true;
        """.trimIndent(),
      )
    }
    assertEquals("sink refused create(1000,1000)", e.message)
    assertEquals(false, engine.evaluate("globalThis.__afterOverflow"))
    // The pending batch was discarded rather than retried on the next flush.
    assertEquals(0, engine.evaluate("globalThis.$DIRECT_CHANNEL.changesLength()"))
    assertTrue("sendBatch" !in sink.events, "events were: ${sink.events}")
  }

  @Test
  fun setRemoveDetachExceptionUnwindsJavaScript() {
    val sink = object : RecordingDirectChangeSink() {
      override fun setRemoveDetach(index: Int) {
        throw IllegalStateException("detach refused")
      }
    }
    installSink(sink)

    val e = assertFailsWith<IllegalStateException> {
      engine.evaluate(
        """
        globalThis.__afterDetach = false;
        globalThis.$DIRECT_CHANNEL.setRemoveDetach(0);
        globalThis.__afterDetach = true;
        """.trimIndent(),
      )
    }
    assertEquals("detach refused", e.message)
    assertEquals(false, engine.evaluate("globalThis.__afterDetach"))
  }

  @Test
  fun stashedFailureDoesNotLeakIntoSubsequentTurn() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)

    // The guest service call catches the direct-bridge failure and returns a normal result, so the
    // stashed Java throwable has no turn boundary left to surface on.
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.app_cash_zipline_inboundChannel = {
        call: function (name, funName, args) {
          try {
            const direct = globalThis.$DIRECT_CHANNEL;
            direct.appendBridgeChange(1, new NotBridged());
            direct.finishChanges();
          } catch (e) {
            // swallowed on purpose
          }
          return 'ok';
        },
        disconnect: function (name) { return true; },
      };
      """.trimIndent(),
    )

    val inbound = engine.getInboundChannel()
    assertEquals("ok", inbound.call("{}"))

    val e = assertFailsWith<JsException> {
      engine.evaluate("notDefinedAnywhere()")
    }
    assertTrue("notDefinedAnywhere" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("NotBridged" !in (e.message ?: ""), "leaked earlier error: ${e.message}")
  }

  @Test
  fun siblingEngineSurvivesFailure() {
    val failing = JsEngine.create()
    val healthy = JsEngine.create()
    try {
      failing.directChangeSink = RecordingDirectChangeSink()
      failing.initDirectChangesChannel()

      assertFailsWith<ZiplineApiMismatchException> {
        failing.evaluate(
          """
          class NotBridged {}
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
          """.trimIndent(),
        )
      }

      val sink = RecordingDirectChangeSink()
      healthy.directChangeSink = sink
      healthy.initDirectChangesChannel()
      healthy.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendCreate(1, 1);
        direct.finishChanges();
        """.trimIndent(),
      )
      assertEquals(listOf("create(1,1)", "sendChanges"), sink.events)
      assertEquals("healthy", healthy.evaluate("'healthy'"))
    } finally {
      failing.close()
      healthy.close()
    }
  }

  @Test
  fun engineClosesCleanlyAfterFailure() {
    val failing = JsEngine.create()
    failing.directChangeSink = RecordingDirectChangeSink()
    failing.initDirectChangesChannel()
    assertFailsWith<ZiplineApiMismatchException> {
      failing.evaluate(
        """
        class NotBridged {}
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(1, new NotBridged());
        direct.finishChanges();
        """.trimIndent(),
      )
    }
    failing.close()
  }

  @Test
  fun propertyChangeValueIsDelivered() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)
    engine.evaluate(
      """
      const direct = globalThis.$DIRECT_CHANNEL;
      direct.appendPropertyChange(3, 4, 5, 'text');
      direct.finishChanges();
      """.trimIndent(),
    )
    assertEquals(listOf("property(3,4,5,\"text\")", "sendChanges"), sink.events)
  }

  /**
   * Object-valued property changes take the JSON-object decoder, which adds a key to a Java list
   * and must not touch the key's local reference afterwards. Run under `-Xcheck:jni` this catches
   * a use-after-delete of that reference.
   */
  @Test
  fun objectValuedPropertyChangeIsDelivered() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)
    engine.evaluate(
      """
      const direct = globalThis.$DIRECT_CHANNEL;
      direct.appendPropertyChange(3, 4, 5, { a: 1, nested: { b: [2, 'x'] } });
      direct.finishChanges();
      """.trimIndent(),
    )
    assertEquals(
      listOf("property(3,4,5,{\"a\":1,\"nested\":{\"b\":[2,\"x\"]}})", "sendChanges"),
      sink.events,
    )
  }

  /**
   * A direct-bridge failure during a Zipline service call that is not swallowed: the stashed
   * throwable is re-thrown verbatim at the channel entry point rather than dropped.
   */
  @Test
  fun unswallowedServiceCallSurfacesFailureToHost() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.app_cash_zipline_inboundChannel = {
        call: function (name, funName, args) {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
          return 'unreachable';
        },
        disconnect: function (name) { return true; },
      };
      """.trimIndent(),
    )

    val inbound = engine.getInboundChannel()
    val e = assertFailsWith<ZiplineApiMismatchException> { inbound.call("{}") }
    assertTrue("NotBridged" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("no converter registered" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue(sink.events.isEmpty(), "events were: ${sink.events}")
    // The engine is still usable for a later turn.
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  /**
   * An unbridged-with-missing-dispatch payload whose change also fails the batch: the failure
   * aborts the turn with the mismatch diagnostic instead of delivering a truncated change.
   */
  @Test
  fun bridgedPayloadWithMissingDispatchFailsTheTurn() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendCreate(1, 1);
        direct.appendBridgeChange(7, { notBridged: true });
        direct.appendCreate(2, 2);
        direct.finishChanges();
        globalThis.__after = true;
        """.trimIndent(),
      )
    }
    assertTrue("BridgeChange payload is not a bridged object" in e.message!!, "message was: ${e.message}")
    // The batch before the failing change was dispatched, the failing change and everything after
    // it were not, and the guest never ran past the flush.
    assertEquals(listOf("create(1,1)"), sink.events)
    assertEquals(null, engine.evaluate("globalThis.__after"))
  }

  /**
   * `callGuestFunction` is a direct engine entry point: a stashed throwable must be re-thrown
   * verbatim there too, not swallowed or replaced with a generic failure.
   */
  @Test
  fun callGuestFunctionSurfacesStashedFailureVerbatim() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.__guestFailsOnPurpose = function() {
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(1, new NotBridged());
        direct.finishChanges();
        return 'unreachable';
      };
      """.trimIndent(),
    )

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.callGuestFunction("__guestFailsOnPurpose")
    }
    assertTrue("NotBridged" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("no converter registered" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue(sink.events.isEmpty(), "events were: ${sink.events}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  /**
   * A direct-bridge failure raised inside a module loaded through the module loader surfaces at
   * `callRequireMethod` with the stashed throwable's class and message.
   */
  @Test
  fun callRequireMethodSurfacesStashedFailure() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)
    engine.installModuleLoader()
    engine.setGlobalProperty("app_cash_zipline_currentModuleId", "failing_module.js")
    engine.evaluate(
      """
      globalThis.define(function(require, exports) {
        return {
          main: function() {
            class NotBridged {}
            const direct = globalThis.$DIRECT_CHANNEL;
            direct.appendBridgeChange(1, new NotBridged());
            direct.finishChanges();
            globalThis.__afterRequireMain = true;
          }
        };
      });
      """.trimIndent(),
      "failing_module.js",
    )

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.callRequireMethod("failing_module.js", "main")
    }
    assertTrue("NotBridged" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue(sink.events.isEmpty(), "events were: ${sink.events}")
    assertEquals(null, engine.evaluate("globalThis.__afterRequireMain"))
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  /**
   * `callGlobalFunctionWithStringArg` is a direct engine entry point too: the direct-bridge failure
   * must be re-thrown verbatim, not turned into an `IllegalStateException` carrying Hermes's text.
   */
  @Test
  fun callGlobalFunctionWithStringArgSurfacesStashedFailure() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.__globalFnFailsOnPurpose = function(arg) {
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(1, new NotBridged());
        direct.finishChanges();
        return 'unreachable';
      };
      """.trimIndent(),
    )

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.callGlobalFunctionWithStringArg("__globalFnFailsOnPurpose", "")
    }
    assertTrue("NotBridged" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue(sink.events.isEmpty(), "events were: ${sink.events}")
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  /**
   * Guest code catching the direct-bridge error must not leave a stale stashed throwable behind: a
   * later turn's own error must surface with its own message.
   */
  @Test
  fun guestCatchLeavesNoStaleFailureForNextCall() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.__guestCatchesFailure = function() {
        try {
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
        } catch (e) {
          // swallowed on purpose
        }
        return 'caught';
      };
      globalThis.__guestThrowsSomethingElse = function() {
        throw new Error('a completely different failure');
      };
      """.trimIndent(),
    )

    assertEquals("caught", engine.callGuestFunction("__guestCatchesFailure"))

    val e = assertFailsWith<JsException> {
      engine.callGuestFunction("__guestThrowsSomethingElse")
    }
    assertTrue("a completely different failure" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("NotBridged" !in (e.message ?: ""), "leaked earlier error: ${e.message}")
  }

  /**
   * Two failure shapes that differ in who catches the JS error: the guest service call catches it
   * and returns normally, and the global function call leaves it uncaught. Either way the turn ends
   * with no Java exception pending, so the next turn (and the JVM) starts clean.
   */
  @Test
  fun failedTurnsLeaveNoPendingJavaException() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)
    engine.evaluate(
      """
      class NotBridged {}
      globalThis.app_cash_zipline_inboundChannel = {
        call: function (name, funName, args) {
          try {
            const direct = globalThis.$DIRECT_CHANNEL;
            direct.appendBridgeChange(1, new NotBridged());
            direct.finishChanges();
          } catch (e) {
            // swallowed on purpose
          }
          return 'ok';
        },
        disconnect: function (name) { return true; },
      };
      globalThis.__globalFnFailsOnPurpose = function(arg) {
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(1, new NotBridged());
        direct.finishChanges();
        return 'unreachable';
      };
      """.trimIndent(),
    )

    val inbound = engine.getInboundChannel()
    assertEquals("ok", inbound.call("{}"))

    val e = assertFailsWith<ZiplineApiMismatchException> {
      engine.callGlobalFunctionWithStringArg("__globalFnFailsOnPurpose", "")
    }
    assertTrue("NotBridged" in (e.message ?: ""), "message was: ${e.message}")

    // A JNI call made with a Java exception still pending aborts the VM; this one would be the
    // next turn to do it.
    assertEquals("alive", engine.evaluate("'alive'"))
  }

  @After fun tearDown() {
    engine.close()
  }
}
