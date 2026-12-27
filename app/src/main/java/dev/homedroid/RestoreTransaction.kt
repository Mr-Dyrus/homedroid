package dev.homedroid

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Stages an entire archive before touching live data. Publication uses same-filesystem moves;
 * every mutation has an inverse, so a failed publication restores the old trees. Libraries are
 * merged, not cleared, even when nested inside a settings root. No Android dependencies.
 *
 * The caller must stop the module during [commit]. This is an exception-safe transaction, not
 * a power-loss journal: callers keep an independent pre-restore archive and disable the module
 * if rollback fails. A process death during publication requires recovery from that archive.
 */
class RestoreTransaction(
    roots: List<AppArchive.Root>,
    library: File?,
    private val move: (Path, Path) -> Unit = { from, to -> Files.move(from, to); Unit },
) : AutoCloseable {
    private val libraryPath = library?.toPath()?.toAbsolutePath()?.normalize()
    private val targets = roots.associate { it.name to it.dir.toPath().toAbsolutePath().normalize() }
    private val temporary = mutableListOf<Path>()
    private val undo = mutableListOf<() -> Unit>()
    private var recoveryNeeded = false
    private var committed = false
    private var staged = false
    private val settings = targets.filterKeys { it != "library" }.values
    private val stages = linkedMapOf<String, Path>()

    init {
        require(targets.size == roots.size) { "duplicate archive roots" }
        require(settings.none { a -> settings.any { b -> a != b && a.startsWith(b) } }) { "overlapping settings roots" }
        require(settings.size == settings.distinct().size) { "duplicate settings paths" }
        require(libraryPath == null || settings.none { it.startsWith(libraryPath) }) { "settings root is inside the library" }
    }

    fun stage(archive: File, progress: (Long) -> Unit = {}) {
        check(!staged && temporary.isEmpty())
        try {
            for ((name, target) in targets) {
                // A nested library's staging directory must be outside its containing settings tree.
                val outer = settings.firstOrNull { target.startsWith(it) } ?: target
                var parent = outer.parent ?: throw IOException("cannot restore a filesystem root")
                while (!Files.isDirectory(parent, NOFOLLOW_LINKS)) parent = parent.parent ?: throw IOException("no staging directory")
                val tmp = Files.createTempDirectory(parent, ".homedroid-restore-")
                temporary.add(tmp)
                stages[name] = tmp.resolve("next")
            }
            val mapped = stages.map { (name, path) ->
                val target = targets.getValue(name)
                val skip = libraryPath?.takeIf { name != "library" && it.startsWith(target) }
                    ?.let { path.resolve(target.relativize(it)).toFile() }
                AppArchive.Root(name, path.toFile(), skip)
            }
            archive.inputStream().use { AppArchive.read(mapped, it, foldersOnly = true, progress = progress) }
            staged = true
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    fun commit() {
        check(staged && !committed)
        // Even an uncaught Error must leave displaced originals available for recovery.
        recoveryNeeded = true
        try {
            for ((name, target) in targets) {
                ensureDirectory(target)
                if (name != "library") clearExceptLibrary(target, stages.getValue(name).parent)
                val next = stages.getValue(name)
                if (Files.exists(next, NOFOLLOW_LINKS)) merge(next, target, stages.getValue(name).parent)
            }
            committed = true
            recoveryNeeded = false
            undo.clear()
        } catch (e: Exception) {
            var rollbackFailure: Exception? = null
            for (reverse in undo.asReversed()) try { reverse() } catch (failure: Exception) {
                e.addSuppressed(failure)
                rollbackFailure = failure
            }
            undo.clear()
            if (rollbackFailure != null) {
                recoveryNeeded = true
                throw RollbackFailed("Restore rollback failed; recover from the pre-restore archive. Recovery files: ${temporary.joinToString()}", e)
            }
            recoveryNeeded = false
            throw e
        }
    }

    private fun ensureDirectory(path: Path) {
        if (Files.isDirectory(path, NOFOLLOW_LINKS)) return
        if (Files.exists(path, NOFOLLOW_LINKS)) throw IOException("restore directory is not a real folder: $path")
        path.parent?.let(::ensureDirectory)
        Files.createDirectory(path)
        undo.add { Files.delete(path); Unit }
    }

    private fun clearExceptLibrary(path: Path, stash: Path) {
        Files.newDirectoryStream(path).use { children ->
            for (child in children) {
                when {
                    child == libraryPath -> Unit
                    libraryPath?.startsWith(child) == true && Files.isDirectory(child, NOFOLLOW_LINKS) -> clearExceptLibrary(child, stash)
                    else -> displace(child, stash)
                }
            }
        }
    }

    private fun displace(path: Path, stash: Path) {
        val saved = stash.resolve("old-${java.util.UUID.randomUUID()}")
        move(path, saved)
        undo.add { move(saved, path) }
    }

    private fun merge(source: Path, target: Path, stash: Path) {
        if (Files.isDirectory(source, NOFOLLOW_LINKS) && Files.isDirectory(target, NOFOLLOW_LINKS)) {
            Files.newDirectoryStream(source).use { children -> for (child in children) merge(child, target.resolve(child.fileName), stash) }
        } else {
            if (Files.exists(target, NOFOLLOW_LINKS)) displace(target, stash)
            move(source, target)
            undo.add { move(target, source) }
        }
    }

    override fun close() {
        // Never delete the only remaining original data after a failed rollback.
        if (!recoveryNeeded) temporary.forEach { deleteTree(it) }
        temporary.clear()
    }

    class RollbackFailed(message: String, cause: Throwable) : IOException(message, cause)

    companion object {
        private fun deleteTree(path: Path) {
            if (!Files.exists(path, NOFOLLOW_LINKS)) return
            Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }
}
