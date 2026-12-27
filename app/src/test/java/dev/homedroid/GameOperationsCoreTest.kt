package dev.homedroid

import org.junit.Assert.*
import org.junit.Test

class GameOperationsCoreTest {
    private val a = "mc-" + "a".repeat(32)
    private val b = "mc-" + "b".repeat(32)
    @Test fun lifecycleOperationsAreScopedAndErrorsSurviveOtherInstances() {
        val t = GameOperationsCore.Tracker()
        val op = t.enqueue(GameOperationsCore.Kind.START, a)
        assertTrue(op.json().getBoolean("cancellable")); assertTrue(t.claim(op.id))
        assertFalse(t.cancel(op.id)); t.finish(op.id, "Failed A")
        val next = t.enqueue(GameOperationsCore.Kind.STOP, b); assertTrue(t.claim(next.id)); t.finish(next.id)
        assertEquals("Failed A", t.latest(a)?.error)
        assertEquals(GameOperationsCore.State.SUCCEEDED, t.latest(b)?.state)
        assertNull(t.current())
    }
    @Test fun cancellationIsAcknowledgedBeforeReleasingAdmissionAndNeverRunsWork() {
        val t = GameOperationsCore.Tracker(); val op = t.enqueue(GameOperationsCore.Kind.RESTART, a)
        assertTrue(t.cancel(op.id)); assertFalse(t.cancel(op.id))
        assertEquals(GameOperationsCore.State.CANCELLING, t.current()?.state)
        try { t.enqueue(GameOperationsCore.Kind.START, b); fail() } catch (_: IllegalStateException) { }
        assertFalse(t.claim(op.id)); assertNull(t.current())
        assertEquals(GameOperationsCore.State.CANCELLED, t.latest(a)?.state)
        val next = t.enqueue(GameOperationsCore.Kind.START, b)
        assertFalse(t.claim(op.id)); t.finish(op.id, "stale")
        assertEquals(next, t.current())
    }
    @Test fun activeWorkCannotBeCancelledAndDuplicateClaimsAreRejected() {
        val t = GameOperationsCore.Tracker(); val op = t.enqueue(GameOperationsCore.Kind.RUNTIME, java = 21)
        assertTrue(t.claim(op.id)); assertFalse(t.claim(op.id)); assertFalse(t.cancel(op.id))
        assertFalse(t.current()!!.json().getBoolean("cancellable"))
        t.finish(op.id); assertEquals(GameOperationsCore.State.SUCCEEDED, t.latest()?.state)
    }
    @Test fun resultsAndErrorsAreBoundedAndCanBeForgotten() {
        val t = GameOperationsCore.Tracker()
        repeat(100) { val op = t.enqueue(GameOperationsCore.Kind.START, a); t.claim(op.id); t.finish(op.id, "x".repeat(3000)) }
        assertEquals(32, t.recent().size); assertEquals(2048, t.latest(a)?.error?.length)
        t.forget(a); assertTrue(t.recent().isEmpty())
    }
    @Test fun rejectedSubmissionIsAnAttributedFailureWithoutRunning() {
        val t = GameOperationsCore.Tracker(); val op = t.enqueue(GameOperationsCore.Kind.START, a)
        t.finish(op.id, "Service is off")
        assertEquals(GameOperationsCore.State.FAILED, t.latest(a)?.state)
        assertFalse(t.claim(op.id)); assertNull(t.current())
    }
    @Test fun newSessionAbandonsQueuedCallbacksButNeverReleasesLiveWork() {
        val t = GameOperationsCore.Tracker(); val old = t.enqueue(GameOperationsCore.Kind.START, a)
        assertEquals(old.id, t.abandonQueued("Service ended")); assertFalse(t.claim(old.id))
        assertEquals(GameOperationsCore.State.FAILED, t.latest(a)?.state)
        val next = t.enqueue(GameOperationsCore.Kind.START, b); assertTrue(t.claim(next.id))
        assertNull(t.abandonQueued("Service ended again")); assertEquals(next.id, t.current()?.id)
        t.finish(old.id, "stale callback"); assertEquals(next.id, t.current()?.id)
    }
    @Test fun cancelledQueuedWorkStaysCancelledWhenSessionEnds() {
        val t = GameOperationsCore.Tracker(); val old = t.enqueue(GameOperationsCore.Kind.START, a)
        t.cancel(old.id); t.abandonQueued("Service ended")
        assertEquals(GameOperationsCore.State.CANCELLED, t.latest(a)?.state)
        assertNull(t.latest(a)?.error)
    }
    @Test fun concurrentClaimAndCancellationHaveExactlyOneWinner() {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            repeat(50) {
                val t = GameOperationsCore.Tracker(); val op = t.enqueue(GameOperationsCore.Kind.START, a)
                val gate = java.util.concurrent.CountDownLatch(1)
                val claim = pool.submit<Boolean> { gate.await(); t.claim(op.id) }
                val cancel = pool.submit<Boolean> { gate.await(); t.cancel(op.id) }
                gate.countDown()
                val claimed = claim.get(3, java.util.concurrent.TimeUnit.SECONDS)
                val cancelled = cancel.get(3, java.util.concurrent.TimeUnit.SECONDS)
                assertTrue(claimed xor cancelled)
                if (claimed) t.finish(op.id)
                assertNull(t.current())
                assertEquals(if (claimed) GameOperationsCore.State.SUCCEEDED else GameOperationsCore.State.CANCELLED, t.latest(a)?.state)
            }
        } finally { pool.shutdownNow() }
    }
    @Test fun validatesTargetsAndRuntimeVersions() {
        for (work in listOf<() -> Unit>(
            { GameOperationsCore.Tracker().enqueue(GameOperationsCore.Kind.START) },
            { GameOperationsCore.Tracker().enqueue(GameOperationsCore.Kind.STOP, "../bad") },
            { GameOperationsCore.Tracker().enqueue(GameOperationsCore.Kind.RUNTIME, a, 21) },
            { GameOperationsCore.Tracker().enqueue(GameOperationsCore.Kind.RUNTIME, java = 18) },
        )) { try { work(); fail() } catch (_: IllegalArgumentException) { } }
    }
}
