package app.cash.zipline

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonElement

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

class DirectBridgeFailureNativeTest {
  private val engine = JsEngine.create()

  private fun installSink(sink: DirectChangeSink) {
    engine.directChangeSink = sink
    engine.initDirectChangesChannel()
  }

  @Test
  fun unbridgedBridgeChangePayloadFailsLoudly() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)

    val e = assertFailsWith<JsException> {
      engine.evaluate(
        """
        class NotBridged {}
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(7, new NotBridged());
        direct.finishChanges();
        """.trimIndent(),
        "direct_bridge_failure.js",
      )
    }
    assertTrue("NotBridged" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue("no converter registered" in (e.message ?: ""), "message was: ${e.message}")
    assertTrue(sink.events.isEmpty(), "events were: ${sink.events}")
  }

  @Test
  fun bridgeChangeWithMissingDispatchMetadataFailsLoudly() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)

    val e = assertFailsWith<JsException> {
      engine.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(7, { notBridged: true });
        direct.finishChanges();
        """.trimIndent(),
        "direct_bridge_failure.js",
      )
    }
    assertTrue("BridgeChange payload is not a bridged object" in (e.message ?: ""), "message was: ${e.message}")
  }

  @Test
  fun sinkDeliveryExceptionAbortsTurnAndSkipsTruncatedBatch() {
    val sink = RecordingDirectChangeSink()
    sink.throwOnCreate = "create(2,2)"
    installSink(sink)

    val e = assertFailsWith<JsException> {
      engine.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendCreate(1, 1);
        direct.appendCreate(2, 2);
        direct.appendCreate(3, 3);
        direct.finishChanges();
        globalThis.__afterFailure = true;
        """.trimIndent(),
        "direct_bridge_failure.js",
      )
    }
    assertTrue("sink refused create(2,2)" in (e.message ?: ""), "message was: ${e.message}")
    assertEquals(null, engine.evaluate("globalThis.__afterFailure", "direct_bridge_failure.js"))
    // The engine still works after the failure.
    assertEquals("alive", engine.evaluate("'alive'", "direct_bridge_failure.js"))
  }

  @Test
  fun sinkSendChangesExceptionPropagates() {
    val sink = RecordingDirectChangeSink()
    sink.throwOnSendChanges = IllegalArgumentException("sink send failed")
    installSink(sink)

    val e = assertFailsWith<JsException> {
      engine.evaluate(
        """
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendCreate(1, 1);
        direct.finishChanges();
        """.trimIndent(),
        "direct_bridge_failure.js",
      )
    }
    assertTrue("sink send failed" in (e.message ?: ""), "message was: ${e.message}")
  }

  @Test
  fun failureDoesNotLeakIntoSubsequentTurn() {
    val sink = RecordingDirectChangeSink()
    installSink(sink)

    assertFailsWith<JsException> {
      engine.evaluate(
        """
        class NotBridged {}
        const direct = globalThis.$DIRECT_CHANNEL;
        direct.appendBridgeChange(1, new NotBridged());
        direct.finishChanges();
        """.trimIndent(),
        "direct_bridge_failure.js",
      )
    }

    val e = assertFailsWith<JsException> {
      engine.evaluate("notDefinedAnywhere()", "direct_bridge_failure.js")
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

      assertFailsWith<JsException> {
        failing.evaluate(
          """
          class NotBridged {}
          const direct = globalThis.$DIRECT_CHANNEL;
          direct.appendBridgeChange(1, new NotBridged());
          direct.finishChanges();
          """.trimIndent(),
          "direct_bridge_failure.js",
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
        "direct_bridge_failure.js",
      )
      assertEquals(listOf("create(1,1)", "sendChanges"), sink.events)
      assertEquals("healthy", healthy.evaluate("'healthy'", "direct_bridge_failure.js"))
    } finally {
      failing.close()
      healthy.close()
    }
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
      "direct_bridge_failure.js",
    )
    assertEquals(listOf("property(3,4,5,\"text\")", "sendChanges"), sink.events)
  }

  @AfterTest
  fun tearDown() {
    engine.close()
  }
}
