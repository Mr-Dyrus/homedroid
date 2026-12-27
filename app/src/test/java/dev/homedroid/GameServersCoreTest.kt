package dev.homedroid

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GameServersCoreTest {
    @Rule @JvmField val tmp = TemporaryFolder()
    private val id = "mc-" + "a".repeat(32)
    private fun body() = JSONObject().put("name", "Survival").put("port", 25566)
    private fun make() = GameServersCore.parse(body(), id, emptyList())
    private fun rejects(block: () -> Unit) { try { block(); fail("Expected rejection") } catch (_: IllegalArgumentException) { } }
    private fun store() = GameServersCore.Store(File(tmp.root, "games"))
    @Test fun onlyReapedTerminalAttemptsClearIntent() {
        assertTrue(GameServersCore.clearRequest(GameServersCore.RunState("stopped", false), false))
        assertFalse(GameServersCore.clearRequest(GameServersCore.RunState("stopped", true), false))
        for (state in listOf("starting", "running", "backoff", "unknown")) {
            for (alive in listOf(false, true)) {
                val run = GameServersCore.RunState(state, alive)
                assertFalse(GameServersCore.clearRequest(run, false))
                assertFalse(GameServersCore.canEdit(false, run))
            }
        }
    }
    @Test fun queuedStartAndRestartSurviveRepeatedStatusReadsOfOldAttempt() {
        val old = GameServersCore.RunState("stopped", false)
        var requested = true
        repeat(100) { if (GameServersCore.clearRequest(old, lifecyclePending = true)) requested = false }
        assertTrue(requested)
        assertFalse(GameServersCore.canEdit(requested, old))
        assertFalse(GameServersCore.clearRequest(GameServersCore.RunState("starting", false), false))
        assertTrue(GameServersCore.clearRequest(old, false)) // Failed job releases the protection too.
    }
    @Test fun missingDaemonPreservesUnreconciledAutostartOrExplicitStart() {
        assertFalse(GameServersCore.clearRequest(null, false))
        assertFalse(GameServersCore.canEdit(true, null))
        assertTrue(GameServersCore.canEdit(false, null))
    }
    @Test fun editsRequireBothReleasedIntentAndCompletedCleanup() {
        val terminal = GameServersCore.RunState("stopped", false)
        assertTrue(GameServersCore.canEdit(false, terminal))
        assertFalse(GameServersCore.canEdit(true, terminal))
        assertFalse(GameServersCore.canEdit(false, terminal.copy(alive = true)))
    }
    @Test fun createsStableIndependentInstancesWithOptInDefaults() {
        val a = GameServersCore.create(body(), emptyList())
        val b = GameServersCore.create(body().put("port", 25567), listOf(a))
        assertNotEquals(a.id, b.id); assertEquals("game-${a.id}", a.service)
        assertFalse(a.acceptEula); assertFalse(a.autoStart); assertFalse(a.restartOnCrash)
        assertEquals(21, a.java); assertEquals("paper", a.software)
    }
    @Test fun refusesInvalidIdsAndCallerChosenIds() {
        listOf("../mc-a", "mc-", "mc-" + "g".repeat(32), "/data/x").forEach { rejects { GameServersCore.checkId(it) } }
        rejects { GameServersCore.create(body().put("id", id), emptyList()) }
    }
    @Test fun validatesTypesBoundsUnknownFieldsAndUnsupportedLoaders() {
        listOf<Any>("1024", 512.1, true, JSONObject.NULL, -1, 16385).forEach { v -> rejects { GameServersCore.parse(body().put("memoryMb", v), id, emptyList()) } }
        listOf<Any>("21", 21.5, 18, true).forEach { v -> rejects { GameServersCore.parse(body().put("java", v), id, emptyList()) } }
        listOf<Any>("true", 1, JSONObject.NULL).forEach { v -> rejects { GameServersCore.parse(body().put("acceptEula", v), id, emptyList()) } }
        listOf("", "x\ny", "x".repeat(81)).forEach { name -> rejects { GameServersCore.parse(body().put("name", name), id, emptyList()) } }
        rejects { GameServersCore.parse(body().put("software", "forge"), id, emptyList()) }
        rejects { GameServersCore.parse(body().put("command", "sh -c evil"), id, emptyList()) }
        rejects { GameServersCore.parse(body().put("game", "rust"), id, emptyList()) }
    }
    @Test fun reservesPortsAcrossStoppedInstancesAndOtherServices() {
        val a = make()
        rejects { GameServersCore.create(body(), listOf(a)) }
        rejects { GameServersCore.create(body(), emptyList(), setOf(25566)) }
        assertEquals(a, GameServersCore.parse(body(), a.id, listOf(a)))
        for (port in listOf(0, 1023, 65536)) rejects { GameServersCore.create(body().put("port", port), emptyList()) }
    }
    @Test fun capsRegistrySizeBeforeCreatingInstance() {
        rejects { GameServersCore.create(body(), List(32) { make() }) }
    }
    @Test fun launchUsesArgvNotUserControlledShellFragments() {
        val a = make().copy(name = "world; touch /tmp/nope", java = 25, memoryMb = 2048)
        val argv = GameServersCore.argv(a)
        assertEquals("/usr/lib/jvm/java-25-openjdk/bin/java", argv.first())
        assertTrue(argv.contains("-Xmx2048M")); assertFalse(argv.any { it.contains("touch") })
        assertEquals(listOf("--port", "25566"), argv.takeLast(2))
    }
    @Test fun consoleIsOneBoundedLineNotAShell() {
        assertEquals("say hello; this is a game command", GameServersCore.command("/say hello; this is a game command"))
        listOf("", " ", "/", "say hello\nstop", "a\rstop", "x\u0000y", "x".repeat(2049)).forEach { rejects { GameServersCore.command(it) } }
    }
    @Test fun registryRoundTripAndDirectoriesAreInstanceScoped() {
        val s = store(); val a = make(); val b = a.copy(id = "mc-" + "b".repeat(32), port = 25567, acceptEula = true)
        s.prepare(a); s.prepare(b); s.save(listOf(a, b))
        assertEquals(listOf(a, b), store().all())
        assertNotEquals(s.dir(a.id), s.dir(b.id))
        assertTrue(File(s.dir(a.id), "eula.txt").readText().contains("eula=false"))
        assertTrue(File(s.dir(b.id), "eula.txt").readText().contains("eula=true"))
        assertTrue(File(tmp.root, "games").listFiles()!!.none { it.name.endsWith(".part") })
    }
    @Test fun prepareDoesNotOverwriteWorldOrProperties() {
        val s = store(); val a = make(); s.prepare(a)
        val world = File(s.dir(a.id), "level.dat").apply { writeText("precious world") }
        val settings = File(s.dir(a.id), "server.properties").apply { writeText("motd=My world\n") }
        s.prepare(a.copy(acceptEula = true))
        assertEquals("precious world", world.readText()); assertEquals("motd=My world\n", settings.readText())
    }
    @Test fun corruptRegistryFailsClosedAndIsNotReset() {
        val s = store(); s.save(listOf(make())); val file = File(tmp.root, "games/instances.json")
        file.writeText("{broken")
        try { s.all(); fail("Expected corrupt registry error") } catch (_: org.json.JSONException) { }
        assertEquals("{broken", file.readText())
    }
    @Test fun rejectsDuplicateIdsPortsAndUnsupportedSchema() {
        val s = store(); val a = make()
        rejects { s.save(listOf(a, a.copy(port = 25567))) }
        rejects { s.save(listOf(a, a.copy(id = "mc-" + "c".repeat(32)))) }
        s.save(listOf(a)); val registry = File(tmp.root, "games/instances.json")
        registry.writeText(JSONObject(registry.readText()).put("schema", 2).toString())
        rejects { s.all() }
    }
    @Test fun doesNotFollowStorageJarOrEulaSymlinks() {
        val s = store(); val a = make(); s.prepare(a)
        val outside = tmp.newFile("outside").apply { writeText("do not overwrite") }
        val eula = File(s.dir(id), "eula.txt"); eula.delete(); Files.createSymbolicLink(eula.toPath(), outside.toPath())
        rejects { s.prepare(a.copy(acceptEula = true)) }
        Files.createSymbolicLink(File(s.dir(id), "server.jar").toPath(), outside.toPath())
        rejects { s.jar(id) }; assertEquals("do not overwrite", outside.readText())
        val dir = s.dir("mc-" + "d".repeat(32)); Files.createSymbolicLink(dir.toPath(), tmp.root.toPath())
        rejects { s.dir(dir.name) }
    }
    @Test fun acceptsRunnableJarWithoutExtractingIt() {
        val jar = tmp.newFile("server.jar")
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("META-INF/MANIFEST.MF")); zip.write("Manifest-Version: 1.0\r\nMain-Class: net.example.Server\r\n\r\n".toByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("../../outside")); zip.write("not extracted".toByteArray()); zip.closeEntry()
        }
        GameServersCore.checkJar(jar); assertFalse(File(tmp.root.parentFile, "outside").exists())
    }
    @Test fun rejectsInvalidZipAsUserInputRatherThanStorageFailure() {
        val jar = tmp.newFile("not-zip.jar").apply { writeText("not a zip archive") }
        rejects { GameServersCore.checkJar(jar) }
    }
    @Test fun rejectsNonRunnableAndOversizedManifestJars() {
        val jar = tmp.newFile("bad.jar")
        ZipOutputStream(jar.outputStream()).use { zip -> zip.putNextEntry(ZipEntry("META-INF/MANIFEST.MF")); zip.write("Manifest-Version: 1.0\r\n\r\n".toByteArray()); zip.closeEntry() }
        rejects { GameServersCore.checkJar(jar) }
        ZipOutputStream(jar.outputStream()).use { zip -> zip.putNextEntry(ZipEntry("META-INF/MANIFEST.MF")); zip.write(ByteArray(65537)); zip.closeEntry() }
        rejects { GameServersCore.checkJar(jar) }
    }
    @Test fun removalFromRegistryKeepsWorldFiles() {
        val s = store(); val a = make(); s.prepare(a); s.save(listOf(a))
        val world = File(s.dir(a.id), "level.dat").apply { writeText("world") }
        s.save(emptyList()); assertTrue(s.all().isEmpty()); assertEquals("world", world.readText())
    }
}
