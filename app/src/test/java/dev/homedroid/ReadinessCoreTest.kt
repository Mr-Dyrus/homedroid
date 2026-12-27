package dev.homedroid

import org.junit.Assert.*
import org.junit.Test

class ReadinessCoreTest {
    private val mode = ReadinessCore.Mode.MINECRAFT
    private val done = "Done (1.234s)! For help, type \"help\""
    private val start = "[12:34:56 INFO]: Starting minecraft server version 1.21.4"
    private val ready = "[12:34:56 INFO]: $done"
    private fun observe(line: String) = ReadinessCore.observe(mode, line)

    @Test fun recognizesModernVanillaAndPaperInfoCompletionFormats() {
        assertEquals(ReadinessCore.Status.READY, observe(ready))
        assertEquals(ReadinessCore.Status.READY, observe("[00:00:00] [Server thread/INFO]: $done"))
        assertEquals(ReadinessCore.Status.READY, observe("[23:59:59 INFO]: Done (12s)! For help, type \"help\" or \"?\""))
        assertEquals(ReadinessCore.Status.STARTING, observe(start))
        assertEquals(ReadinessCore.Status.STOPPING, observe("[12:34:56] [Server thread/INFO]: Stopping server"))
    }

    @Test fun acceptsBoundedSgrColorsButNotOtherTerminalControls() {
        assertEquals(ReadinessCore.Status.READY, observe("\u001b[32m$ready\u001b[0m"))
        for (line in listOf("\u001b[2J$ready", "$ready\r", "$ready\n", "$ready\u0000", "$ready\t")) {
            assertNull(line, observe(line))
        }
    }

    @Test fun rejectsPlayerChatPluginMessagesAndEmbeddedCompletionText() {
        for (message in listOf("<Steve> $done", "[Not Secure] <Steve> $done", "[Plugin] $done", "say $done", "$done extra")) {
            assertNull(message, observe("[12:34:56 INFO]: $message"))
        }
        assertNull(observe(done))
        assertNull(observe("prefix $ready"))
        assertNull(observe("2013-07-01 12:34:56 [INFO] $done")) // Unsupported legacy format: remain unconfirmed.
    }

    @Test fun rejectsUnknownThreadsLevelsTimestampsAndMalformedDurations() {
        for (prefix in listOf("[12:34:56 WARN]: ", "[12:34:56] [Async thread/INFO]: ", "[Plugin INFO]: ", "[24:00:00 INFO]: ", "[12:60:00 INFO]: ")) {
            assertNull(prefix, observe(prefix + done))
        }
        for (duration in listOf("", "-1", "NaN", "1e2", "abc", "999999999", "1.1234567890")) {
            assertNull(duration, observe("[12:34:56 INFO]: Done (${duration}s)! For help, type \"help\""))
        }
        assertNull(observe("x".repeat(10_000) + ready))
    }

    @Test fun startsUnconfirmedAndOnlyNewRecognizedOutputChangesReadiness() {
        val tracker = ReadinessCore.Tracker(mode)
        assertEquals(ReadinessCore.Status.INACTIVE, tracker.snapshot.status)
        val attempt = tracker.begin()
        assertEquals(ReadinessCore.Status.UNCONFIRMED, tracker.snapshot.status)
        repeat(100) { tracker.line(attempt, "Unrecognized output") }
        assertEquals(ReadinessCore.Status.UNCONFIRMED, tracker.snapshot.status)
        tracker.line(attempt, start)
        assertEquals(ReadinessCore.Status.STARTING, tracker.snapshot.status)
        tracker.line(attempt, ready)
        assertEquals(ReadinessCore.Status.READY, tracker.snapshot.status)
        tracker.line(attempt, start)
        assertEquals(ReadinessCore.Status.READY, tracker.snapshot.status)
    }

    @Test fun newAttemptRejectsOldOutputAndOldEndEvents() {
        val tracker = ReadinessCore.Tracker(mode)
        val first = tracker.begin(); tracker.line(first, ready)
        val second = tracker.begin()
        assertTrue(second > first)
        tracker.line(first, ready); tracker.end(first); tracker.stopping(first)
        assertEquals(ReadinessCore.Status.UNCONFIRMED, tracker.snapshot.status)
        tracker.line(second, ready)
        assertEquals(ReadinessCore.Status.READY, tracker.snapshot.status)
        tracker.end(first)
        assertEquals(ReadinessCore.Status.READY, tracker.snapshot.status)
        tracker.end(second)
        assertEquals(ReadinessCore.Status.INACTIVE, tracker.snapshot.status)
        tracker.line(second, ready); tracker.stopping(second)
        assertEquals(ReadinessCore.Status.INACTIVE, tracker.snapshot.status)
    }

    @Test fun requestedStopWinsOverLateReadyAndNextAttemptStartsFresh() {
        val tracker = ReadinessCore.Tracker(mode)
        val attempt = tracker.begin()
        tracker.stopping(); tracker.line(attempt, ready)
        assertEquals(ReadinessCore.Status.STOPPING, tracker.snapshot.status)
        tracker.end(attempt)
        val next = tracker.begin()
        assertEquals(ReadinessCore.Status.UNCONFIRMED, tracker.snapshot.status)
        tracker.line(next, ready)
        assertEquals(ReadinessCore.Status.READY, tracker.snapshot.status)
    }

    @Test fun observedStopAlsoWinsOverLateReady() {
        val tracker = ReadinessCore.Tracker(mode)
        val attempt = tracker.begin(); tracker.line(attempt, ready)
        tracker.line(attempt, "[12:34:56 INFO]: Stopping server")
        tracker.line(attempt, ready)
        assertEquals(ReadinessCore.Status.STOPPING, tracker.snapshot.status)
    }
}
