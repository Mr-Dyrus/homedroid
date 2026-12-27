package dev.homedroid

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FilePublicationTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun concurrentNoOverwriteUploadsPublishExactlyOneIntactFile() {
        val destination = File(tmp.root, "upload")
        val ready = CountDownLatch(8)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val jobs = (0 until 8).map { n ->
                val staged = tmp.newFile("part-$n").apply { writeText("content-$n".repeat(10000)) }
                pool.submit<Boolean> {
                    ready.countDown(); start.await()
                    try { FilePublication.publish(staged, destination); true }
                    catch (_: FileAlreadyExistsException) { false }
                }
            }
            assertTrue(ready.await(3, TimeUnit.SECONDS)); start.countDown()
            assertEquals(1, jobs.count { it.get(5, TimeUnit.SECONDS) })
            assertTrue((0 until 8).any { destination.readText() == "content-$it".repeat(10000) })
        } finally { start.countDown(); pool.shutdownNow() }
    }

    @Test fun aDestinationCreatedDuringUploadIsNotClobberedUnlessRequested() {
        val staged = tmp.newFile("stage").apply { writeText("new") }
        val dest = tmp.newFile("dest").apply { writeText("existing") }
        assertThrows(FileAlreadyExistsException::class.java) { FilePublication.publish(staged, dest) }
        assertEquals("existing", dest.readText())
        assertEquals("new", staged.readText())
        FilePublication.publish(staged, dest, overwrite = true)
        assertEquals("new", dest.readText())
        assertFalse(staged.exists())
    }
}
