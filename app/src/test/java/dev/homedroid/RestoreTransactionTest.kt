package dev.homedroid

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

class RestoreTransactionTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun archive(roots: List<AppArchive.Root>): File = tmp.newFile().apply {
        outputStream().use { AppArchive.write(roots, it) }
    }

    @Test fun settingsOnlyRestorePreservesNestedStalwartMail() {
        val live = tmp.newFolder("stalwart")
        val mail = File(live, "data").apply { mkdirs(); File(this, "mail.db").writeText("precious mail") }
        File(live, "old.conf").writeText("old")
        val source = tmp.newFolder("backup").apply { File(this, "new.conf").writeText("restored") }
        RestoreTransaction(listOf(AppArchive.Root("data0", live)), mail).use {
            it.stage(archive(listOf(AppArchive.Root("data0", source))))
            assertTrue("staging must not mutate the live tree", File(live, "old.conf").exists())
            it.commit()
        }
        assertEquals("precious mail", File(mail, "mail.db").readText())
        assertEquals("restored", File(live, "new.conf").readText())
        assertFalse(File(live, "old.conf").exists())
    }

    @Test fun includedNestedLibraryIsMergedAndSettingsAreReplaced() {
        val live = tmp.newFolder("live")
        val lib = File(live, "parent/library").apply { mkdirs(); File(this, "keep").writeText("keep"); File(this, "replace").writeText("old") }
        File(live, "old").writeText("old")
        val settings = tmp.newFolder("settings").apply { File(this, "config").writeText("new") }
        val media = tmp.newFolder("media").apply { File(this, "replace").writeText("new"); File(this, "added").writeText("added") }
        val backup = archive(listOf(AppArchive.Root("data0", settings), AppArchive.Root("library", media)))
        RestoreTransaction(listOf(AppArchive.Root("data0", live), AppArchive.Root("library", lib)), lib).use {
            it.stage(backup); it.commit()
        }
        assertFalse(File(live, "old").exists())
        assertEquals("new", File(live, "config").readText())
        assertEquals("keep", File(lib, "keep").readText())
        assertEquals("new", File(lib, "replace").readText())
        assertEquals("added", File(lib, "added").readText())
    }

    @Test fun publicationFailureRollsBackAllRootsIncludingLibraryMerges() {
        val live = tmp.newFolder("live-rollback").apply { File(this, "old").writeText("original") }
        val lib = tmp.newFolder("lib-rollback").apply { File(this, "mail").writeText("original mail") }
        val settings = tmp.newFolder("settings-rollback").apply { File(this, "new").writeText("new") }
        val media = tmp.newFolder("media-rollback").apply { File(this, "mail").writeText("changed mail") }
        val backup = archive(listOf(AppArchive.Root("data0", settings), AppArchive.Root("library", media)))
        var moves = 0
        RestoreTransaction(listOf(AppArchive.Root("data0", live), AppArchive.Root("library", lib)), lib, move = { from, to ->
            if (++moves == 4) throw IOException("injected full disk")
            Files.move(from, to); Unit
        }).use {
            it.stage(backup)
            assertThrows(IOException::class.java) { it.commit() }
        }
        assertEquals("original", File(live, "old").readText())
        assertFalse(File(live, "new").exists())
        assertEquals("original mail", File(lib, "mail").readText())
    }

    @Test fun invalidPathsAndTruncatedArchivesFailBeforeAnyLiveMutation() {
        val live = tmp.newFolder("invalid-live").apply { File(this, "keep").writeText("safe") }
        for (name in listOf("data0/../outside", "data0", "data0/child")) {
            val bad = tmp.newFile().apply {
                DataOutputStream(outputStream()).use { out ->
                    out.write("HDMOVE1\n".toByteArray()); out.writeByte('F'.code); out.writeUTF(name)
                    out.writeInt(-1); out.writeLong(0); out.writeLong(100); out.writeByte(1)
                }
            }
            RestoreTransaction(listOf(AppArchive.Root("data0", live)), null).use {
                assertThrows(IOException::class.java) { it.stage(bad) }
            }
            assertEquals("safe", File(live, "keep").readText())
            assertEquals(listOf("keep"), live.list()!!.toList())
        }
    }

    @Test fun settingsCannotReplaceALibraryAncestorWithAFile() {
        val live = tmp.newFolder("protected")
        val library = File(live, "parent/library").apply { mkdirs(); File(this, "keep").writeText("safe") }
        val source = tmp.newFolder("bad-settings").apply { File(this, "parent").writeText("not a directory") }
        RestoreTransaction(listOf(AppArchive.Root("data0", live)), library).use {
            assertThrows(IOException::class.java) { it.stage(archive(listOf(AppArchive.Root("data0", source)))) }
        }
        assertEquals("safe", File(library, "keep").readText())
    }
    @Test fun failedRollbackKeepsRecoveryFilesInsteadOfDeletingOriginals() {
        val live = tmp.newFolder("failed-rollback").apply { File(this, "old").writeText("irreplaceable") }
        val source = tmp.newFolder("failed-source").apply { File(this, "new").writeText("new") }
        var moves = 0
        val transaction = RestoreTransaction(listOf(AppArchive.Root("data0", live)), null, move = { from, to ->
            if (++moves >= 2) throw IOException("storage disconnected")
            Files.move(from, to); Unit
        })
        transaction.stage(archive(listOf(AppArchive.Root("data0", source))))
        assertThrows(RestoreTransaction.RollbackFailed::class.java) { transaction.commit() }
        transaction.close()
        val recovery = tmp.root.listFiles()!!.filter { it.name.startsWith(".homedroid-restore-") }
        assertTrue(recovery.isNotEmpty())
        assertTrue(recovery.any { folder -> folder.walkTopDown().any { it.isFile && it.readText() == "irreplaceable" } })
    }

}
