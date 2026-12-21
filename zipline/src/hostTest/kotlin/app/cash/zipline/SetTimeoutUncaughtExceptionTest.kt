package app.cash.zipline

import app.cash.zipline.testing.EchoRequest
import app.cash.zipline.testing.EchoResponse
import app.cash.zipline.testing.SuspendingEchoService
import app.cash.zipline.testing.loadTestingJs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SetTimeoutUncaughtExceptionTest {
  private val dispatcher = StandardTestDispatcher()
  private val uncaughtExceptions = mutableListOf<Throwable>()

  private val eventListener = object : EventListener() {
    override fun uncaughtException(zipline: Zipline, exception: Throwable) {
      uncaughtExceptions += exception
    }
  }

  private val zipline = Zipline.create(dispatcher, eventListener = eventListener)

  @BeforeTest fun setUp() = runTest(dispatcher) {
    zipline.loadTestingJs()
    zipline.jsEngine.evaluate("testing.app.cash.zipline.testing.initZipline()")
  }

  @AfterTest fun tearDown() = runTest(dispatcher) {
    zipline.close()
  }

  @Test fun setTimeoutCallbackExceptionIsReportedToEventListener() = runTest(dispatcher) {
    zipline.jsEngine.evaluate(
      """
      setTimeout(function() {
        throw new Error('timer exploded');
      }, 100);
      """.trimIndent(),
    )

    delay(200L)

    assertEquals(1, uncaughtExceptions.size, "uncaught exceptions: $uncaughtExceptions")
    assertTrue(
      "timer exploded" in (uncaughtExceptions.single().message ?: ""),
      "message was: ${uncaughtExceptions.single().message}",
    )
    // The host thread survives and the engine is still usable.
    assertEquals("alive", zipline.jsEngine.evaluate("'alive'"))
  }

  @Test fun setTimeoutDirectBridgeFailureIsReportedToEventListener() = runTest(dispatcher) {
    zipline.jsEngine.directChangeSink = object : DirectChangeSink {
      override fun createCreate(id: Int, tag: Int) = throw IllegalStateException("sink refused")
      override fun createPropertyChange(id: Int, widgetTag: Int, propertyTag: Int, value: kotlinx.serialization.json.JsonElement) = Unit
      override fun createModifierChange(id: Int, elements: List<Pair<Int, kotlinx.serialization.json.JsonElement>>) = Unit
      override fun createAdd(id: Int, childrenTag: Int, childId: Int, index: Int) = Unit
      override fun createRemove(id: Int, childrenTag: Int, index: Int, detach: Boolean) = Unit
      override fun createMove(id: Int, childrenTag: Int, fromIndex: Int, toIndex: Int, count: Int) = Unit
      override fun createBridgeChange(id: Int, wrapped: Any?) = Unit
      override fun setRemoveDetach(index: Int) = Unit
      override fun sendBatch() = Unit
      override fun sendChanges() = Unit
    }
    zipline.jsEngine.initDirectChangesChannel()

    zipline.jsEngine.evaluate(
      """
      setTimeout(function() {
        globalThis.app_cash_redwood_directSendChanges.appendCreate(1, 1);
        globalThis.app_cash_redwood_directSendChanges.finishChanges();
      }, 100);
      """.trimIndent(),
    )

    delay(200L)

    assertEquals(1, uncaughtExceptions.size, "uncaught exceptions: $uncaughtExceptions")
    assertTrue(
      "sink refused" in (uncaughtExceptions.single().message ?: ""),
      "message was: ${uncaughtExceptions.single().message}",
    )
  }

  @Test fun ziplineCloseCancellationIsNotReported() = runTest(dispatcher) {
    zipline.jsEngine.evaluate(
      """
      setTimeout(function() {
        globalThis.__shouldNotRun = true;
      }, 100);
      """.trimIndent(),
    )

    zipline.close()
    delay(200L)

    assertTrue(uncaughtExceptions.isEmpty(), "uncaught exceptions: $uncaughtExceptions")
  }

  /**
   * A timer scheduled from inside another timer callback is a separate guest turn, scheduled after
   * the host turn that started the chain has returned. Its failure must be reported to the
   * listener and leave the host thread alive.
   */
  @Test fun setTimeoutScheduledFromTimerCallbackIsReported() = runTest(dispatcher) {
    zipline.jsEngine.evaluate(
      """
      setTimeout(function() {
        setTimeout(function() {
          throw new Error('nested timer exploded');
        }, 10);
      }, 10);
      """.trimIndent(),
    )

    delay(300L)

    assertEquals(1, uncaughtExceptions.size, "uncaught exceptions: $uncaughtExceptions")
    assertTrue(
      "nested timer exploded" in (uncaughtExceptions.single().message ?: ""),
      "message was: ${uncaughtExceptions.single().message}",
    )
    // The host thread survives and the engine is still usable.
    assertEquals("alive", zipline.jsEngine.evaluate("'alive'"))
  }

  /**
   * A host suspending call that is still in flight when [Zipline.close] runs is cancelled as part
   * of close. That cancellation is not a session failure and must not be reported.
   */
  @Test fun ziplineCloseCancelsInFlightSuspendingCallWithoutReporting() = runTest(dispatcher) {
    val hostSuspended = CompletableDeferred<Unit>()
    zipline.bind<SuspendingEchoService>(
      "jvmAwaitForeverService",
      object : SuspendingEchoService {
        override suspend fun suspendingEcho(request: EchoRequest): EchoResponse {
          hostSuspended.complete(Unit)
          // Never resumes: the call stays in flight until Zipline.close() cancels it.
          awaitCancellation()
        }
      },
    )
    zipline.jsEngine.evaluate("testing.app.cash.zipline.testing.callHostAwaitForever()")

    assertTrue(hostSuspended.isCompleted, "the host suspend should have been reached")
    assertTrue(uncaughtExceptions.isEmpty(), "uncaught exceptions: $uncaughtExceptions")

    // The guest call is still in flight when the engine closes.
    zipline.close()
    delay(200L)

    assertTrue(uncaughtExceptions.isEmpty(), "uncaught exceptions: $uncaughtExceptions")
  }
}
