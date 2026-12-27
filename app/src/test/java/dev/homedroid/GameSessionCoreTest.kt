package dev.homedroid

import org.junit.Assert.*
import org.junit.Test

class GameSessionCoreTest {
    private val a = "mc-" + "a".repeat(32)
    private val b = "mc-" + "b".repeat(32)
    private val terminal = GameServersCore.RunState("stopped", false)
    @Test fun newSessionRunsOnlySavedAutostartAndDiscardsManualIntent() {
        val s = GameSessionCore(setOf(a)); s.want(b)
        assertEquals(setOf(a, b), s.requested(null, emptyMap(), null))
        s.begin(setOf(a), null)
        assertEquals(setOf(a), s.requested(Any(), emptyMap(), null))
    }
    @Test fun previousSupervisorTerminalStateCannotCancelNewSessionAutostart() {
        val old = Any(); val next = Any(); val s = GameSessionCore(emptySet())
        s.begin(setOf(a), old)
        repeat(10) { assertEquals(setOf(a), s.requested(old, mapOf(a to terminal), null)) }
        assertEquals(setOf(a), s.requested(next, emptyMap(), null))
        assertTrue(s.requested(next, mapOf(a to terminal), null).isEmpty())
    }
    @Test fun queuedTargetIsProtectedButNotOtherTerminalInstances() {
        val s = GameSessionCore(setOf(a, b)); val owner = Any()
        assertEquals(setOf(a), s.requested(owner, mapOf(a to terminal, b to terminal), a))
        assertTrue(s.requested(owner, mapOf(a to terminal), null).isEmpty())
    }
    @Test fun backoffStartingAndIncompleteCleanupNeverClearIntent() {
        val owner = Any(); val s = GameSessionCore(setOf(a))
        for (run in listOf(GameServersCore.RunState("backoff", false), GameServersCore.RunState("starting", false), terminal.copy(alive = true))) {
            assertEquals(setOf(a), s.requested(owner, mapOf(a to run), null))
        }
    }
    @Test fun stoppingAutostartDoesNotReenableItUntilNextServiceSession() {
        val s = GameSessionCore(setOf(a)); s.stop(a)
        assertTrue(s.requested(Any(), emptyMap(), null).isEmpty())
        s.begin(setOf(a), null)
        assertEquals(setOf(a), s.requested(Any(), emptyMap(), null))
    }
    @Test fun snapshotsAreIndependentAndMissingSupervisorPreservesRequestedIntent() {
        val s = GameSessionCore(setOf(a)); val before = s.requested(Any(), emptyMap(), null)
        s.want(b)
        assertEquals(setOf(a), before)
        assertEquals(setOf(a, b), s.requested(null, emptyMap(), null))
    }
    @Test fun newlyCreatedAutostartIsNotAdoptedIntoExistingSessionWithoutExplicitStart() {
        val s = GameSessionCore(emptySet())
        assertTrue(s.requested(Any(), emptyMap(), null).isEmpty())
        s.begin(setOf(b), null)
        assertEquals(setOf(b), s.requested(Any(), emptyMap(), null))
    }
}
