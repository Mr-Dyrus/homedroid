package dev.homedroid

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Shared by all file-browser instances: bounded locks, unique staging, late no-clobber check. */
object FilePublication {
    private val locks = Array(64) { Any() }

    fun publish(staged: File, destination: File, overwrite: Boolean = false) {
        val path = destination.toPath().toAbsolutePath().normalize()
        synchronized(locks[(path.hashCode() and Int.MAX_VALUE) % locks.size]) {
            if (overwrite) Files.move(staged.toPath(), path, REPLACE_EXISTING)
            else Files.move(staged.toPath(), path)
        }
    }
}
