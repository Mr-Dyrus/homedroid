package dev.homedroid

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

class GameInstallCoreTest {
    private fun jar(): ByteArray = ByteArrayOutputStream().also { out ->
        val manifest = Manifest().apply { mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"; mainAttributes[Attributes.Name.MAIN_CLASS] = "Example" }
        JarOutputStream(out, manifest).close()
    }.toByteArray()
    private fun artifact(bytes: ByteArray = jar()) = GameCatalogCore.Artifact("paper", "1.21.4", "123", 21, 21,
        "https://fill-data.papermc.io/v1/objects/${"a".repeat(64)}/paper.jar", "SHA-256", GameCatalog.hash(bytes, "SHA-256"), bytes.size.toLong())
    private fun rejects(work: () -> Unit) { try { work(); fail("Expected rejection") } catch (_: IllegalArgumentException) { } }
    private fun directory(work: (File) -> Unit) { val dir = Files.createTempDirectory("game-install-test").toFile(); try { work(dir) } finally { dir.deleteRecursively() } }
    @Test fun verifiedStreamChecksLengthDigestAndReportsActualBytes() {
        val bytes = jar(); val out = ByteArrayOutputStream(); val progress = mutableListOf<Long>()
        assertEquals(bytes.size.toLong(), GameInstallCore.copyVerified(bytes.inputStream(), out, artifact(bytes), progress = { progress += it }))
        assertArrayEquals(bytes, out.toByteArray()); assertEquals(bytes.size.toLong(), progress.last())
        rejects { GameInstallCore.copyVerified(bytes.inputStream(), ByteArrayOutputStream(), artifact(bytes).copy(checksum = "0".repeat(64))) }
        rejects { GameInstallCore.copyVerified(bytes.inputStream(), ByteArrayOutputStream(), artifact(bytes).copy(size = bytes.size + 1L)) }
        rejects { GameInstallCore.copyVerified(bytes.inputStream(), ByteArrayOutputStream(), artifact(bytes).copy(size = bytes.size - 1L)) }
        rejects { GameInstallCore.copyVerified(byteArrayOf().inputStream(), ByteArrayOutputStream(), artifact(bytes).copy(size = null)) }
    }
    @Test fun publishedSha1IsSupportedWithoutPretendingItIsSha256() {
        val bytes = jar()
        val a = artifact(bytes).copy(algorithm = "SHA-1", checksum = GameCatalog.hash(bytes, "SHA-1"))
        GameInstallCore.copyVerified(bytes.inputStream(), ByteArrayOutputStream(), a)
        rejects { GameInstallCore.copyVerified(bytes.inputStream(), ByteArrayOutputStream(), a.copy(algorithm = "MD5")) }
    }
    @Test fun transferHasWholeOperationDeadline() {
        var calls = 0
        try {
            GameInstallCore.copyVerified(jar().inputStream(), ByteArrayOutputStream(), artifact(), clock = { if (calls++ == 0) 0 else 301_000_000_000L })
            fail("Expected deadline")
        } catch (_: IllegalStateException) { }
    }
    @Test fun initialActivationKeepsEulaAndWritesMetadataAndRunnableJar() = directory { dir ->
        File(dir, "eula.txt").writeText("eula=true\n")
        val temp = File.createTempFile(".game-download-", ".part", dir).apply { writeBytes(jar()) }
        GameInstallCore.activate(dir, temp, artifact())
        assertFalse(temp.exists()); assertEquals("eula=true\n", File(dir, "eula.txt").readText())
        assertEquals("1.21.4", GameInstallCore.installed(dir)!!.getString("version"))
        GameServersCore.checkJar(File(dir, "server.jar"))
        rejects { GameInstallCore.firstInstall(dir) }
        GameInstallCore.clearMetadata(dir); assertNull(GameInstallCore.installed(dir))
        assertTrue(File(dir, "server.jar").exists())
    }
    @Test fun worldOrExistingExecutableCanNeverBeSilentlyReplaced() = directory { dir ->
        val world = File(dir, "world").apply { mkdir() }
        File(world, "level.dat").writeText("precious")
        rejects { GameInstallCore.firstInstall(dir) }; assertEquals("precious", File(world, "level.dat").readText())
        world.deleteRecursively(); File(dir, "server.jar").writeText("original")
        rejects { GameInstallCore.firstInstall(dir) }; assertEquals("original", File(dir, "server.jar").readText())
    }
    @Test fun recoveryOnlyCleansOwnedStagingAndIgnoresIncompleteMetadata() = directory { dir ->
        File(dir, "installed.json").writeText("not committed")
        assertNull(GameInstallCore.installed(dir))
        val stale = File(dir, ".game-download-123.part").apply { writeText("cut off") }
        GameInstallCore.recover(dir); assertFalse(stale.exists())
        val other = File(dir, ".upload.part").apply { writeText("not ours") }
        rejects { GameInstallCore.recover(dir) }; assertTrue(other.exists())
    }
    @Test fun symlinksInDirectoryOrDestinationsAreRejected() = directory { dir ->
        val target = File(dir, "target").apply { mkdir() }
        val link = File(dir, "link")
        Files.createSymbolicLink(link.toPath(), target.toPath())
        rejects { GameInstallCore.file(link, "server.jar") }
        rejects { GameInstallCore.firstInstall(dir) }
        Files.createSymbolicLink(File(target, "installed.json").toPath(), File(dir, "metadata").toPath())
        rejects { GameInstallCore.installed(target) }
    }
    @Test fun nonRunnableArchiveCannotActivateAndDoesNotLeaveMetadata() = directory { dir ->
        val temp = File.createTempFile(".game-download-", ".part", dir).apply { writeText("not a jar") }
        rejects { GameInstallCore.activate(dir, temp, artifact()) }
        assertFalse(File(dir, "server.jar").exists()); assertFalse(File(dir, "installed.json").exists())
    }
    @Test fun progressIsInstanceScopedMonotonicAndStaleUpdatesAreIgnored() {
        val tracker = GameOperationsCore.Tracker()
        val id = "mc-" + "a".repeat(32)
        val op = tracker.enqueue(GameOperationsCore.Kind.INSTALL, id)
        tracker.progress(op.id, 10, 100); assertEquals(0L, tracker.current()!!.bytes)
        assertTrue(tracker.claim(op.id)); tracker.progress(op.id, 10, 100)
        assertEquals(10L, tracker.current()!!.bytes)
        rejects { tracker.progress(op.id, 9, 100) }; rejects { tracker.progress(op.id, 101, 100) }
        tracker.finish(op.id)
        val next = tracker.enqueue(GameOperationsCore.Kind.INSTALL, id); tracker.claim(next.id)
        tracker.progress(op.id, 99, 100); assertEquals(0L, tracker.current()!!.bytes)
        tracker.finish(next.id, "network failure"); assertEquals("failed", tracker.latest(id)!!.json().getString("state"))
    }
}
