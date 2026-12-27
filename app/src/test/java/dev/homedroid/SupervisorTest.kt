package dev.homedroid

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object SupervisorTestHelper {
    @JvmStatic
    fun main(args: Array<String>) {
        val mode = args.getOrElse(0) { "normal" }
        val tag = args.getOrElse(1) { "" }
        if (mode == "minecraft-console" || mode == "minecraft-quiet") {
            println("READY pid=${ProcessHandle.current().pid()} tag=$tag")
            if (mode != "minecraft-quiet") println("[12:34:56 INFO]: Starting minecraft server version 1.21.4")
            System.out.flush()
            val done = "[12:34:56 INFO]: Done (1.234s)! For help, type \"help\""
            while (true) {
                val line = readlnOrNull() ?: return
                when (line) {
                    "ready" -> println(done)
                    "fake" -> println("[12:34:56 INFO]: <Steve> Done (1.234s)! For help, type \"help\"")
                    "crash" -> System.exit(3)
                    "stop" -> {
                        println("[12:34:56 INFO]: Stopping server")
                        println(done) // A deliberately late ready event must not reverse stopping.
                        System.out.flush(); Thread.sleep(250); return
                    }
                }
                System.out.flush()
            }
        }
        if (mode == "exit3") {
            println("READY pid=${ProcessHandle.current().pid()} tag=$tag")
            System.out.flush()
            Thread.sleep(150)
            System.exit(3)
        }
        if (mode == "console") {
            println("READY pid=${ProcessHandle.current().pid()} tag=$tag")
            System.out.flush()
            val input = System.`in`.bufferedReader()
            while (true) {
                val line = input.readLine() ?: break
                println("COMMAND $line"); System.out.flush()
                if (line == "stop") { println("WORLD SAVED"); System.out.flush(); return }
            }
            return
        }
        if (mode == "stubborn") {
            Runtime.getRuntime().addShutdownHook(Thread {
                try {
                    Thread.sleep(60_000)
                } catch (_: InterruptedException) {
                }
            })
        } else if (mode == "slow") {
            Runtime.getRuntime().addShutdownHook(Thread {
                try {
                    Thread.sleep(250)
                } catch (_: InterruptedException) {
                }
            })
        } else if (mode == "close-stdout-on-term") {
            Runtime.getRuntime().addShutdownHook(Thread {
                System.out.close()
                System.err.close()
                try {
                    Thread.sleep(300)
                } catch (_: InterruptedException) {
                }
            })
        }
        println("READY pid=${ProcessHandle.current().pid()} tag=$tag")
        System.out.flush()
        while (true) {
            try {
                Thread.sleep(500)
            } catch (_: InterruptedException) {
                if (mode != "stubborn") break
            }
        }
    }
}

class SupervisorTest {
    @Rule @JvmField val tmp = TemporaryFolder()

    private val created = mutableListOf<Supervisor>()

    @After
    fun tearDown() {
        for (sv in created.asReversed()) sv.stop()
        created.clear()
    }

    private fun helperSpec(name: String, mode: String = "normal", tag: String = mode): Spec {
        val javaBin = File(System.getProperty("java.home"), "bin/java").path
        val cp = System.getProperty("java.class.path")
        return Spec(
            name = name,
            command = listOf(javaBin, "-cp", cp, "dev.homedroid.SupervisorTestHelper", mode, tag),
        )
    }

    private fun newSupervisor(
        specs: List<Spec>,
        graceMs: Long = 2_000L,
        killWaitMs: Long = 1_500L,
        signals: MutableList<Pair<Int, Boolean>> = Collections.synchronizedList(mutableListOf()),
        logs: File = tmp.newFolder("logs-${created.size}"),
        persistLogs: Boolean = true,
        rootSignal: (Spec, Boolean) -> Boolean = { _, _ -> false },
        onExit: (Spec, Int, Long) -> Unit = { _, _, _ -> },
        beforeStart: (List<Spec>, List<Spec>) -> Unit = { _, _ -> },
        startWaits: Map<String, List<StartOrderCore.Wait>> = emptyMap(),
        portOpen: (Int) -> Boolean = { false },
        waitTimeoutMs: Long = 60_000L,
    ): Supervisor {
        val workdir = tmp.newFolder("work-${created.size}")
        return Supervisor(
            logsDir = logs,
            defaultWorkdir = workdir,
            baseEnv = { emptyMap() },
            specs = specs,
            commandPrefix = { emptyList() },
            groupOf = { it },
            signalGroup = { pgid, force ->
                signals += pgid to force
                // Return false so Process.destroy() / destroyForcibly() also executes in JVM tests.
                false
            },
            clockMs = { System.nanoTime() / 1_000_000L },
            graceMs = graceMs,
            killWaitMs = killWaitMs,
            persistLogs = { persistLogs },
            // A long interval: only close() can have written what reaches the file during a test.
            openLog = { BufferedLogFile(it, 1 shl 20, persist = { persistLogs }, intervalMs = 600_000L) },
            rootSignal = rootSignal,
            onExit = onExit,
            beforeStart = beforeStart,
            startWaits = startWaits,
            portOpen = portOpen,
            waitTimeoutMs = waitTimeoutMs,
            waitPollMs = 20L,
        ).also { created += it }
    }

    @Test fun interactiveServerSavesOnStopWithoutRestartingSibling() {
        val game = helperSpec("game", mode = "console").copy(interactive = true, stopCommand = "stop", stopGraceMs = 2000)
        val sv = newSupervisor(listOf(game, helperSpec("other"))).also { it.start() }
        val d = daemon(sv, "game")
        val gamePid = awaitReadyPid(d); val otherPid = awaitReadyPid(daemon(sv, "other"))
        assertTrue(d.sendCommand("say hello"))
        assertFalse(d.sendCommand("say hello\nstop"))
        val deadline = System.nanoTime() + 3_000_000_000L
        while (!d.log.tail(20).contains("COMMAND say hello") && System.nanoTime() < deadline) Thread.sleep(10)
        sv.remove(listOf("game"))
        awaitDead(gamePid)
        assertTrue(d.log.tail(20).contains("COMMAND say hello"))
        assertTrue(d.log.tail(20).contains("WORLD SAVED"))
        assertEquals(otherPid, awaitReadyPid(daemon(sv, "other")))
        assertTrue(isAlive(otherPid))
    }

    private fun minecraftSpec(name: String, mode: String = "minecraft-console") = helperSpec(name, mode).copy(
        interactive = true, stopCommand = "stop", stopGraceMs = 2000, readiness = ReadinessCore.Mode.MINECRAFT,
    )

    private fun awaitReadiness(d: Supervisor.Daemon, status: ReadinessCore.Status, afterAttempt: Long = 0) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while ((d.readiness?.status != status || (d.readiness?.attempt ?: 0) <= afterAttempt) && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(status, d.readiness?.status)
        assertTrue((d.readiness?.attempt ?: 0) > afterAttempt)
    }

    @Test fun readinessIgnoresPersistedLogsAndDoesNotAffectReconcileOrSiblings() {
        val logs = tmp.newFolder("readiness-logs")
        File(logs, "minecraft.log").writeText("[12:34:56 INFO]: Done (1.234s)! For help, type \"help\"\n")
        val game = minecraftSpec("minecraft")
        val sibling = minecraftSpec("sibling-minecraft")
        val unrelated = helperSpec("other-service")
        val specs = listOf(game, sibling, unrelated)
        val sv = newSupervisor(specs, logs = logs).also { it.start() }
        val d = daemon(sv, game.name); awaitReadyPid(d); awaitReadiness(d, ReadinessCore.Status.STARTING)
        val siblingDaemon = daemon(sv, sibling.name); val siblingPid = awaitReadyPid(siblingDaemon)
        val other = daemon(sv, unrelated.name); val otherPid = awaitReadyPid(other)
        assertTrue(d.log.tail(200).any { it.contains("Done (") }) // Seeded output is still visible, never parsed.
        assertTrue(d.sendCommand("fake"))
        assertTrue(d.sendCommand("ready")); awaitReadiness(d, ReadinessCore.Status.READY)
        assertTrue(sv.reconcile(specs).isEmpty)
        assertSame(d, daemon(sv, game.name)); assertSame(siblingDaemon, daemon(sv, sibling.name)); assertSame(other, daemon(sv, unrelated.name))
        assertEquals(siblingPid, awaitReadyPid(siblingDaemon)); assertEquals(otherPid, awaitReadyPid(other))
        assertTrue(d.sendCommand("stop"))
        assertEquals(ReadinessCore.Status.STOPPING, d.readiness?.status)
        assertFalse(GameServersCore.canEdit(false, gameRun(d)))
        awaitGameTerminal(d)
        assertEquals(ReadinessCore.Status.INACTIVE, d.readiness?.status)
    }

    @Test fun crashBackoffAndNewProcessAttemptDiscardPriorReadyState() {
        val game = minecraftSpec("crash-readiness")
        val sv = newSupervisor(listOf(game)).also { it.start() }
        val d = daemon(sv, game.name); awaitReadyPid(d)
        assertTrue(d.sendCommand("ready")); awaitReadiness(d, ReadinessCore.Status.READY)
        val attempt = d.readiness!!.attempt
        assertTrue(d.sendCommand("crash"))
        val deadline = System.nanoTime() + 5_000_000_000L
        while (d.state != Supervisor.State.BACKOFF && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(Supervisor.State.BACKOFF, d.state)
        assertEquals(ReadinessCore.Status.INACTIVE, d.readiness?.status)
        awaitReadiness(d, ReadinessCore.Status.STARTING, afterAttempt = attempt)
        assertTrue(d.log.tail(200).any { it.contains("Done (") })
        assertFalse(GameServersCore.canEdit(false, gameRun(d)))
    }

    @Test fun replacementDaemonCannotReuseOldReadyLogOrDisturbSibling() {
        val game = minecraftSpec("replacement")
        val other = helperSpec("kept")
        val sv = newSupervisor(listOf(game, other)).also { it.start() }
        val first = daemon(sv, game.name); awaitReadyPid(first)
        val kept = daemon(sv, other.name); val keptPid = awaitReadyPid(kept)
        assertTrue(first.sendCommand("ready")); awaitReadiness(first, ReadinessCore.Status.READY)
        sv.reconcile(listOf(game, other), setOf(game.name))
        val next = daemon(sv, game.name)
        assertNotSame(first, next); awaitReadyPid(next); awaitReadiness(next, ReadinessCore.Status.STARTING)
        assertSame(kept, daemon(sv, other.name)); assertEquals(keptPid, awaitReadyPid(kept))
    }

    @Test fun unsupportedOutputRemainsUnconfirmedAndLaunchFailureIsInactive() {
        val game = minecraftSpec("quiet", "minecraft-quiet")
        val broken = minecraftSpec("broken").copy(command = listOf("/no-such-readiness-test-executable"), restartOnExit = false)
        val sv = newSupervisor(listOf(game, broken)).also { it.start() }
        val d = daemon(sv, game.name); awaitReadyPid(d)
        assertTrue(d.sendCommand("fake")); awaitReadiness(d, ReadinessCore.Status.UNCONFIRMED)
        val failed = daemon(sv, broken.name); awaitGameTerminal(failed)
        assertEquals(ReadinessCore.Status.INACTIVE, failed.readiness?.status)
    }

    private fun gameRun(d: Supervisor.Daemon) = GameServersCore.RunState(d.state.name.lowercase(), d.isAlive())

    private fun awaitGameTerminal(d: Supervisor.Daemon) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!gameRun(d).terminal && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("daemon must finish cleanup and its supervision thread", gameRun(d).terminal)
    }

    @Test fun terminalEditAndUnrelatedReconcileDoNotResurrectGameOrRestartSiblings() {
        val game = helperSpec("game-edit", mode = "console").copy(interactive = true)
        val sibling = helperSpec("other-minecraft", mode = "console").copy(interactive = true)
        val unrelated = helperSpec("unrelated-service")
        val sv = newSupervisor(listOf(game, sibling, unrelated)).also { it.start() }
        val d = daemon(sv, game.name); awaitReadyPid(d)
        val siblingDaemon = daemon(sv, sibling.name); val siblingPid = awaitReadyPid(siblingDaemon)
        val otherDaemon = daemon(sv, unrelated.name); val otherPid = awaitReadyPid(otherDaemon)
        assertTrue(d.sendCommand("stop")); awaitGameTerminal(d)
        val requested = !GameServersCore.clearRequest(gameRun(d), false)
        assertFalse(requested); assertTrue(GameServersCore.canEdit(requested, gameRun(d)))
        // An edited command would restart the terminal daemon if stale intent entered desired.
        val edited = game.copy(command = game.command + "edited")
        val plan = sv.reconcile((if (requested) listOf(edited) else emptyList()) + sibling + unrelated)
        assertTrue(plan.toStart.isEmpty()); assertEquals(listOf(game.name), plan.toStop)
        assertSame(siblingDaemon, daemon(sv, sibling.name)); assertEquals(siblingPid, awaitReadyPid(siblingDaemon))
        assertSame(otherDaemon, daemon(sv, unrelated.name)); assertEquals(otherPid, awaitReadyPid(otherDaemon))
    }

    @Test fun failedNonRestartingAttemptReleasesIntentAndFileLock() {
        val game = helperSpec("failed-game", mode = "exit3").copy(interactive = true, restartOnExit = false)
        val sv = newSupervisor(listOf(game)).also { it.start() }
        val d = daemon(sv, game.name); awaitReadyPid(d); awaitGameTerminal(d)
        assertTrue(GameServersCore.clearRequest(gameRun(d), false))
        assertTrue(GameServersCore.canEdit(false, gameRun(d)))
    }

    @Test fun crashBackoffRetainsIntentAndBlocksFileChanges() {
        val game = helperSpec("crashing-game", mode = "exit3").copy(interactive = true, restartOnExit = true)
        val sv = newSupervisor(listOf(game)).also { it.start() }
        val d = daemon(sv, game.name); awaitReadyPid(d)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (d.state != Supervisor.State.BACKOFF && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(Supervisor.State.BACKOFF, d.state)
        assertFalse(GameServersCore.clearRequest(gameRun(d), false))
        assertFalse(GameServersCore.canEdit(false, gameRun(d)))
    }

    @Test fun consoleWritesAreBoundedAndNonBlockingForChildThatDoesNotRead() {
        val game = helperSpec("blocked-input").copy(interactive = true)
        val sv = newSupervisor(listOf(game)).also { it.start() }
        val d = daemon(sv, game.name); awaitReadyPid(d)
        val begin = System.nanoTime(); var refused = false
        repeat(500) { if (!d.sendCommand("x".repeat(2048))) refused = true }
        assertTrue("full console queue must reject work", refused)
        assertTrue("HTTP-facing enqueue must not wait on a child pipe", (System.nanoTime() - begin) < 2_000_000_000L)
    }

    @Test fun nonRestartingProcessStopsAfterUnexpectedExit() {
        val game = helperSpec("no-restart", mode = "exit3").copy(restartOnExit = false)
        val sv = newSupervisor(listOf(game)).also { it.start() }
        val d = daemon(sv, game.name); val pid = awaitReadyPid(d); awaitDead(pid)
        val deadline = System.nanoTime() + 3_000_000_000L
        while (d.state != Supervisor.State.STOPPED && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(Supervisor.State.STOPPED, d.state); assertEquals(0, d.restarts)
    }

    @Test fun cleanInteractiveExitDoesNotRestartEvenWhenCrashRestartsAreEnabled() {
        val game = helperSpec("clean-console", mode = "console").copy(interactive = true, restartOnExit = true)
        val sv = newSupervisor(listOf(game)).also { it.start() }
        val d = daemon(sv, game.name); val pid = awaitReadyPid(d)
        assertTrue(d.sendCommand("stop")); awaitDead(pid)
        val deadline = System.nanoTime() + 3_000_000_000L
        while (d.state != Supervisor.State.STOPPED && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(Supervisor.State.STOPPED, d.state); assertEquals(0, d.restarts)
    }

    @Test fun unresponsiveInteractiveServerIsKilledAfterItsBoundedSaveDeadline() {
        val game = helperSpec("ignores-stop").copy(interactive = true, stopCommand = "stop", stopGraceMs = 150)
        val sv = newSupervisor(listOf(game), graceMs = 50).also { it.start() }
        val d = daemon(sv, game.name); val pid = awaitReadyPid(d)
        val begin = System.nanoTime()
        sv.remove(listOf(game.name)); awaitDead(pid)
        assertTrue((System.nanoTime() - begin) < 3_000_000_000L)
        assertFalse(d.sendCommand("say too late")); assertTrue(sv.daemons.isEmpty())
    }

    @Test fun stoppingWritesTheBufferedTailOfTheLog() {
        val logs = tmp.newFolder("tail-logs")
        val sv = newSupervisor(listOf(helperSpec("alpha", tag = "tail")), logs = logs).also { it.start() }
        val pid = awaitReadyPid(daemon(sv, "alpha"))
        val file = File(logs, "alpha.log")
        assertFalse("lines are buffered, not written one by one", file.exists())
        sv.stop()
        awaitDead(pid)
        // The daemon's thread closes its log as the output ends; give it a moment past the exit.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!(file.isFile && file.readText().contains("tag=tail")) && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(file.readText().contains("READY pid=$pid tag=tail"))
        // The next start shows it again.
        val again = newSupervisor(listOf(helperSpec("alpha", tag = "next")), logs = logs)
        assertTrue(daemon(again, "alpha").log.tail(10).any { it.contains("tag=tail") })
    }

    @Test fun memoryOnlyLogsNeverTouchTheLogFile() {
        val logs = tmp.newFolder("memory-logs")
        File(logs, "alpha.log").writeText("from an earlier run\n")
        val sv = newSupervisor(listOf(helperSpec("alpha", tag = "mem")), logs = logs, persistLogs = false).also { it.start() }
        val d = daemon(sv, "alpha")
        val pid = awaitReadyPid(d)
        assertFalse("no seeding from disk", d.log.tail(10).any { it.contains("earlier run") })
        sv.stop()
        awaitDead(pid)
        assertEquals("from an earlier run\n", File(logs, "alpha.log").readText())
        assertTrue(d.log.tail(10).any { it.contains("tag=mem") })
    }

    @Test fun rootDaemonsAreSignalledThroughTheRootHookAndOthersAreNot() {
        val asked = Collections.synchronizedList(mutableListOf<Pair<String, Boolean>>())
        val signals = Collections.synchronizedList(mutableListOf<Pair<Int, Boolean>>())
        val chroot = helperSpec("chroot-one").let { it.copy(command = it.command + "/files/run/chroot/launcher.sh") }
        val plain = helperSpec("plain-one")
        val sv = newSupervisor(
            listOf(chroot, plain), signals = signals,
            rootSignal = { spec, force -> asked += spec.name to force; RootChrootCore.isChroot(spec.command) },
        ).also { it.start() }
        val pidC = awaitReadyPid(daemon(sv, "chroot-one"))
        val pidP = awaitReadyPid(daemon(sv, "plain-one"))
        sv.stop()
        awaitDead(pidC)
        awaitDead(pidP)
        assertTrue(asked.contains("chroot-one" to false))
        // The hook is asked about every daemon; it answers false for proot ones, which are signalled as before.
        assertTrue(asked.contains("plain-one" to false))
        assertTrue("the su client's group is still signalled", signals.any { it.first == pidC.toInt() })
        assertTrue(signals.any { it.first == pidP.toInt() })
    }

    @Test fun exitHookHearsOfDaemonsThatStopOnTheirOwnOnly() {
        val exits = Collections.synchronizedList(mutableListOf<Triple<String, Int, Long>>())
        val sv = newSupervisor(
            listOf(helperSpec("quitter", mode = "exit3")),
            onExit = { spec, code, ranMs -> exits += Triple(spec.name, code, ranMs) },
        ).also { it.start() }
        val deadline = System.nanoTime() + 10_000_000_000L
        while (exits.isEmpty() && System.nanoTime() < deadline) Thread.sleep(20)
        assertEquals("quitter", exits.first().first)
        assertEquals(3, exits.first().second)
        assertTrue(exits.first().third in 0..5_000)
        sv.stop()
        val before = exits.size
        val sv2 = newSupervisor(listOf(helperSpec("steady")), onExit = { spec, code, ranMs -> exits += Triple(spec.name, code, ranMs) }).also { it.start() }
        awaitReadyPid(daemon(sv2, "steady"))
        sv2.stop()
        Thread.sleep(200)
        assertTrue("a stop we asked for isn't reported", exits.drop(before).none { it.first == "steady" })
    }

    @Test fun filesAreHandedBackAfterTheOldDaemonEndsAndBeforeTheNewOneStarts() {
        val proot = helperSpec("moved", tag = "proot")
        val chroot = proot.copy(command = proot.command + "/files/run/chroot/launcher.sh")
        val other = helperSpec("other")
        var pid = 0L
        val seen = Collections.synchronizedList(mutableListOf<String>())
        lateinit var sv: Supervisor
        sv = newSupervisor(listOf(chroot, other), beforeStart = { stopped, starting ->
            val alive = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
            seen += "${RootChrootCore.handback(stopped, starting)} alive=$alive listed=${sv.daemons.first { it.spec.name == "moved" }.spec == chroot}"
            throw IllegalStateException("a failed handback must not keep modules down")
        }).also { it.start() }
        pid = awaitReadyPid(daemon(sv, "moved"))
        val otherPid = awaitReadyPid(daemon(sv, "other"))
        sv.reconcile(listOf(proot, other))
        assertEquals(listOf("[moved] alive=false listed=true"), seen.toList())
        awaitReadyPid(daemon(sv, "moved"), excludePid = pid)
        assertEquals("an unchanged daemon keeps running", otherPid, awaitReadyPid(daemon(sv, "other")))
        sv.reconcile(listOf(proot, other))
        assertEquals("nothing to hand back when nothing changes", 1, seen.size)
    }

    private fun daemon(sv: Supervisor, name: String): Supervisor.Daemon =
        sv.daemons.firstOrNull { it.spec.name == name } ?: fail("Missing daemon $name").let { throw AssertionError() }

    private fun awaitReadyPid(
        d: Supervisor.Daemon,
        excludePid: Long? = null,
        expectedTag: String? = null,
        timeoutMs: Long = 10_000L,
    ): Long {
        val pat = Regex("""READY pid=(\d+) tag=(.*)""")
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            // Daemon seeds LogRing from prior log files on restart, so inspect newest lines first.
            for (line in d.log.tail(20).asReversed()) {
                val m = pat.find(line) ?: continue
                val pid = m.groupValues[1].toLong()
                val tag = m.groupValues[2]
                if ((excludePid == null || pid != excludePid) && (expectedTag == null || tag == expectedTag)) {
                    return pid
                }
            }
            Thread.sleep(20)
        }
        fail("Timed out waiting for READY in ${d.spec.name}; log=${d.log.tail(20)}")
        return -1L
    }

    private fun isAlive(pid: Long): Boolean = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    private fun awaitDead(pid: Long, timeoutMs: Long = 5_000L) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (!isAlive(pid)) return
            Thread.sleep(20)
        }
        assertFalse("Process $pid should have exited", isAlive(pid))
    }

    private fun ready(d: Supervisor.Daemon) = d.log.tail(50).any { it.startsWith("READY") }

    @Test fun daemonWaitsForItsDependencyPortThenStarts() {
        val open = java.util.concurrent.atomic.AtomicBoolean(false)
        val sv = newSupervisor(
            listOf(helperSpec("mosquitto"), helperSpec("homeassistant")),
            startWaits = mapOf("homeassistant" to listOf(StartOrderCore.Wait("mosquitto", 18830))),
            portOpen = { it == 18830 && open.get() },
        ).also { it.start() }
        awaitReadyPid(daemon(sv, "mosquitto"))
        Thread.sleep(300)
        assertFalse("starts only once the dependency listens", ready(daemon(sv, "homeassistant")))
        assertTrue(daemon(sv, "homeassistant").log.tail(10).any { "waiting for mosquitto (port 18830)" in it })
        open.set(true)
        awaitReadyPid(daemon(sv, "homeassistant"))
        assertTrue(daemon(sv, "homeassistant").log.tail(20).any { "mosquitto ready after" in it })
    }

    @Test fun daemonStartsAnywayWhenTheDependencyNeverListens() {
        val sv = newSupervisor(
            listOf(helperSpec("homeassistant")),
            startWaits = mapOf("homeassistant" to listOf(StartOrderCore.Wait("mosquitto", 18830))),
            waitTimeoutMs = 300L,
        ).also { it.start() }
        awaitReadyPid(daemon(sv, "homeassistant"))
        assertTrue(daemon(sv, "homeassistant").log.tail(20).any { "mosquitto not ready after" in it && "starting anyway" in it })
    }

    @Test fun stoppingWhileWaitingEndsTheDaemonWithoutStartingIt() {
        val sv = newSupervisor(
            listOf(helperSpec("homeassistant")),
            startWaits = mapOf("homeassistant" to listOf(StartOrderCore.Wait("mosquitto", 18830))),
        ).also { it.start() }
        val d = daemon(sv, "homeassistant")
        Thread.sleep(150)
        val t0 = System.nanoTime()
        sv.stop()
        assertTrue("stop doesn't sit out the 60 s wait", (System.nanoTime() - t0) < 5_000_000_000L)
        assertFalse(ready(d))
        assertEquals(Supervisor.State.STOPPED, d.state)
    }

    @Test fun reconcileChangingWaitsOrRestartingADependencyLeavesDependentsRunning() {
        val dep1 = helperSpec("mosquitto", tag = "v1")
        val user = helperSpec("homeassistant")
        val sv = newSupervisor(
            listOf(dep1, user),
            startWaits = mapOf("homeassistant" to listOf(StartOrderCore.Wait("mosquitto", 18830))),
            portOpen = { true },
        ).also { it.start() }
        val userDaemon = daemon(sv, "homeassistant")
        val userPid = awaitReadyPid(userDaemon)
        val depPid = awaitReadyPid(daemon(sv, "mosquitto"))

        // New or removed dependencies change nothing that runs.
        val none = sv.reconcile(listOf(dep1, user), startWaits = emptyMap())
        assertTrue(none.isEmpty)
        assertSame(userDaemon, daemon(sv, "homeassistant"))

        // The dependency itself restarts; the dependent keeps its process.
        val plan = sv.reconcile(listOf(helperSpec("mosquitto", tag = "v2"), user), startWaits = mapOf("homeassistant" to listOf(StartOrderCore.Wait("mosquitto", 18830))))
        assertEquals(listOf("mosquitto"), plan.toStop)
        assertEquals(listOf("homeassistant"), plan.unchanged)
        awaitReadyPid(daemon(sv, "mosquitto"), excludePid = depPid, expectedTag = "v2")
        assertSame(userDaemon, daemon(sv, "homeassistant"))
        assertTrue(isAlive(userPid))
    }

    @Test fun reconcileKeepsUnchangedSpecRunning() {
        val specA = helperSpec("alpha", tag = "v1")
        val specB = helperSpec("beta", tag = "v1")
        val sv = newSupervisor(listOf(specA)).also { it.start() }

        val origDaemonA = daemon(sv, "alpha")
        val pidA = awaitReadyPid(origDaemonA)

        val plan = sv.reconcile(listOf(specA, specB))
        assertEquals(emptyList<String>(), plan.toStop)
        assertEquals(listOf(specB), plan.toStart)
        assertEquals(listOf("alpha"), plan.unchanged)

        val pidB = awaitReadyPid(daemon(sv, "beta"))
        assertSame(origDaemonA, daemon(sv, "alpha"))
        assertTrue(isAlive(pidA))
        assertTrue(isAlive(pidB))
    }

    @Test fun reconcileRestartsChangedSpec() {
        val specA1 = helperSpec("alpha", tag = "v1")
        val specA2 = helperSpec("alpha", tag = "v2")
        val specB = helperSpec("beta", tag = "v1")
        val sv = newSupervisor(listOf(specA1, specB)).also { it.start() }

        val origDaemonA = daemon(sv, "alpha")
        val pidA1 = awaitReadyPid(origDaemonA, expectedTag = "v1")
        val origB = daemon(sv, "beta")
        val pidB = awaitReadyPid(origB, expectedTag = "v1")

        val plan = sv.reconcile(listOf(specA2, specB))
        assertEquals(listOf("alpha"), plan.toStop)
        assertEquals(listOf(specA2), plan.toStart)
        assertEquals(listOf("beta"), plan.unchanged)

        awaitDead(pidA1)
        val newDaemonA = daemon(sv, "alpha")
        assertNotSame(origDaemonA, newDaemonA)
        val pidA2 = awaitReadyPid(newDaemonA, excludePid = pidA1, expectedTag = "v2")
        assertNotEquals(pidA1, pidA2)
        assertSame(origB, daemon(sv, "beta"))
        assertTrue(isAlive(pidB))
    }

    @Test fun reconcileStopsRemovedSpec() {
        val specA = helperSpec("alpha")
        val specB = helperSpec("beta")
        val sv = newSupervisor(listOf(specA, specB)).also { it.start() }

        val origA = daemon(sv, "alpha")
        val pidA = awaitReadyPid(origA)
        val pidB = awaitReadyPid(daemon(sv, "beta"))

        val plan = sv.reconcile(listOf(specA))
        assertEquals(listOf("beta"), plan.toStop)
        assertEquals(emptyList<Spec>(), plan.toStart)
        assertEquals(listOf("alpha"), plan.unchanged)

        assertEquals(listOf("alpha"), sv.daemons.map { it.spec.name })
        awaitDead(pidB)
        assertSame(origA, daemon(sv, "alpha"))
        assertTrue(isAlive(pidA))
    }

    @Test fun reconcileForceRestartsOnlyListedIds() {
        val specA = helperSpec("alpha")
        val specB = helperSpec("beta")
        val sv = newSupervisor(listOf(specA, specB)).also { it.start() }

        val origDaemonA = daemon(sv, "alpha")
        val pidA1 = awaitReadyPid(origDaemonA)
        val origB = daemon(sv, "beta")
        val pidB = awaitReadyPid(origB)

        val plan = sv.reconcile(listOf(specA, specB), forceRestart = setOf("alpha", "absent"))
        assertEquals(listOf("alpha"), plan.toStop)
        assertEquals(listOf(specA), plan.toStart)
        assertEquals(listOf("beta"), plan.unchanged)

        awaitDead(pidA1)
        val newDaemonA = daemon(sv, "alpha")
        assertNotSame(origDaemonA, newDaemonA)
        val pidA2 = awaitReadyPid(newDaemonA, excludePid = pidA1)
        assertNotEquals(pidA1, pidA2)
        assertSame(origB, daemon(sv, "beta"))
        assertTrue(isAlive(pidB))
    }

    @Test fun reconcileForceKillsDaemonWhenHaltTimesOut() {
        val signals = Collections.synchronizedList(mutableListOf<Pair<Int, Boolean>>())
        val stubborn = helperSpec("stubborn", mode = "stubborn", tag = "hang")
        val sv = newSupervisor(
            specs = listOf(stubborn),
            graceMs = 250L,
            killWaitMs = 2_000L,
            signals = signals,
        ).also { it.start() }

        val pid = awaitReadyPid(daemon(sv, "stubborn"))
        val t0 = System.nanoTime()
        val plan = sv.reconcile(emptyList())
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertEquals(listOf("stubborn"), plan.toStop)
        assertTrue(sv.daemons.isEmpty())
        awaitDead(pid)

        assertTrue("Expected halt to wait out grace period before force kill (elapsed=${elapsedMs}ms)", elapsedMs >= 200L)
        assertTrue("Expected graceful signal (force=false), got $signals", signals.any { !it.second })
        assertTrue("Expected force-kill signal (force=true) after grace timeout, got $signals", signals.any { it.second })
    }

    @Test fun reconcileAlwaysSweepsProcessGroupAfterLeaderExits() {
        val signals = Collections.synchronizedList(mutableListOf<Pair<Int, Boolean>>())
        val normal = helperSpec("normal", mode = "normal")
        val sv = newSupervisor(
            specs = listOf(normal),
            graceMs = 2_000L,
            killWaitMs = 1_500L,
            signals = signals,
        ).also { it.start() }

        val pid = awaitReadyPid(daemon(sv, "normal"))
        val plan = sv.reconcile(emptyList())
        assertEquals(listOf("normal"), plan.toStop)
        assertTrue(sv.daemons.isEmpty())
        awaitDead(pid)

        assertTrue("Expected graceful signal (force=false), got $signals", signals.any { !it.second })
        assertTrue("Expected process-group force-kill sweep (force=true) even after leader exited, got $signals", signals.any { it.second })
    }

    @Test fun removeKeepsDaemonInDaemonsUntilProcessExits() {
        val slow = helperSpec("slow", mode = "slow")
        val sv = newSupervisor(listOf(slow), graceMs = 2_000L, killWaitMs = 1_500L).also { it.start() }
        val pid = awaitReadyPid(daemon(sv, "slow"))

        val done = CountDownLatch(1)
        val t = Thread {
            sv.remove(listOf("slow"))
            done.countDown()
        }.apply { isDaemon = true; start() }

        // While the slow shutdown hook (~250ms) is still running, the daemon stays listed in sv.daemons.
        Thread.sleep(60)
        val listed = sv.daemons.any { it.spec.name == "slow" }
        if (isAlive(pid)) {
            assertTrue("Expected daemon to remain in sv.daemons while still alive", listed)
        }

        assertTrue("remove timed out", done.await(5, TimeUnit.SECONDS))
        t.join(1_000)
        assertTrue(sv.daemons.isEmpty())
        assertFalse("Process $pid should already have exited when remove() returned", isAlive(pid))
    }

    @Test fun removeWaitsForGracefulExitEvenWhenStdoutClosesEarly() {
        val earlyEof = helperSpec("early-eof", mode = "close-stdout-on-term")
        val sv = newSupervisor(listOf(earlyEof), graceMs = 2_000L, killWaitMs = 1_500L).also { it.start() }
        val origDaemon = daemon(sv, "early-eof")
        val pid = awaitReadyPid(origDaemon)

        val done = CountDownLatch(1)
        val elapsedMs = AtomicLong(-1L)
        val t = Thread {
            val t0 = System.nanoTime()
            sv.remove(listOf("early-eof"))
            elapsedMs.set((System.nanoTime() - t0) / 1_000_000L)
            done.countDown()
        }.apply { isDaemon = true; start() }

        Thread.sleep(80)
        val listed = sv.daemons.any { it.spec.name == "early-eof" }
        if (isAlive(pid)) {
            assertTrue("Expected daemon to remain in sv.daemons while still alive", listed)
        }

        assertTrue("remove timed out", done.await(5, TimeUnit.SECONDS))
        t.join(1_000)
        assertTrue(sv.daemons.isEmpty())
        assertFalse("Process $pid should have exited before remove() returned", isAlive(pid))
        assertTrue(
            "Expected graceful shutdown delay to complete after early stdout EOF (elapsed=${elapsedMs.get()}ms)",
            elapsedMs.get() >= 200L,
        )
        assertFalse(
            "Expected no spurious InterruptedException log entry, got ${origDaemon.log.tail(20)}",
            origDaemon.log.tail(20).any { it == "! null" },
        )
    }
}
