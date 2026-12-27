package dev.homedroid

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/** Stopped, empty-instance provisioning only. Never a world update/downgrade mechanism. */
object GameInstallCore {
    private val temporary = Regex("\\.game-download-[A-Za-z0-9-]+\\.part")
    fun file(dir: File, name: String): File {
        require(!Files.isSymbolicLink(dir.toPath())) { "Invalid instance directory" }
        return File(dir, name).also {
            require(!Files.isSymbolicLink(it.toPath()) && it.canonicalFile.parentFile == dir.canonicalFile) { "Invalid installation path" }
        }
    }
    fun firstInstall(dir: File) {
        require(dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) { "Invalid instance directory" }
        val entries = dir.listFiles() ?: error("Cannot read instance directory")
        require(entries.all { !Files.isSymbolicLink(it.toPath()) && it.isFile &&
            (it.name == "eula.txt" || it.name == "installed.json" || temporary.matches(it.name)) }) {
            "Automatic installation requires an empty instance; existing jars and world data are never replaced"
        }
    }
    /** Remove only our abandoned transfer files, not worlds, uploads or unrelated retained files. */
    fun recover(dir: File) {
        firstInstall(dir)
        dir.listFiles().orEmpty().filter { temporary.matches(it.name) }.forEach { check(it.delete()) { "Cannot remove interrupted download" } }
    }
    fun copyVerified(input: InputStream, output: OutputStream, artifact: GameCatalogCore.Artifact,
                     clock: () -> Long = System::nanoTime, progress: (Long) -> Unit = {}): Long {
        require(artifact.algorithm in setOf("SHA-1", "SHA-256"))
        require(Regex(if (artifact.algorithm == "SHA-1") "[a-f0-9]{40}" else "[a-f0-9]{64}").matches(artifact.checksum))
        require(artifact.size == null || artifact.size in 1..GameServersCore.MAX_JAR)
        val digest = MessageDigest.getInstance(artifact.algorithm)
        val deadline = clock() + 300_000_000_000L
        val buffer = ByteArray(64 * 1024)
        var count = 0L
        while (true) {
            check(clock() < deadline) { "Server download timed out" }
            val n = input.read(buffer); if (n < 0) break
            count += n
            require(count <= GameServersCore.MAX_JAR && (artifact.size == null || count <= artifact.size)) { "Server download is too large" }
            output.write(buffer, 0, n); digest.update(buffer, 0, n); progress(count)
        }
        require(count > 0 && (artifact.size == null || count == artifact.size)) { "Server download was cut off" }
        require(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == artifact.checksum) { "Server download checksum mismatch" }
        return count
    }
    fun installed(dir: File): JSONObject? {
        val jar = file(dir, "server.jar")
        val meta = file(dir, "installed.json")
        if (!jar.isFile || !meta.isFile) return null
        require(meta.length() <= 8192) { "Installed metadata is too large" }
        return JSONObject(meta.readText()).also { require(it.getInt("schema") == 1) }
    }
    fun clearMetadata(dir: File) {
        val meta = file(dir, "installed.json")
        check(!meta.exists() || meta.delete()) { "Cannot clear installed metadata" }
    }
    /** configuredSha256 is computed locally before acquiring the manager monitor, never from HTTP. */
    fun activate(dir: File, temp: File, artifact: GameCatalogCore.Artifact, configuredSha256: String? = null) {
        // Revalidate: a symlink or unexpected world written during the transfer fails closed.
        firstInstall(dir)
        require(temp.parentFile?.canonicalFile == dir.canonicalFile && temporary.matches(temp.name) && !Files.isSymbolicLink(temp.toPath()))
        GameServersCore.checkJar(temp)
        val meta = artifact.json().put("schema", 1)
        if (artifact.software == "fabric") {
            val sha256 = configuredSha256 ?: GameFabricCore.sha256(temp)
            require(Regex("[a-f0-9]{64}").matches(sha256)) { "Invalid configured Fabric jar revision" }
            meta.put("recipe", "fabric-unattended-v1").put("jarSha256", sha256)
        }
        val staging = File.createTempFile(".game-download-", ".part", dir)
        try {
            staging.outputStream().use { out -> out.write(meta.toString().toByteArray(Charsets.UTF_8)); out.fd.sync() }
            // Metadata first: after a crash it is ignored without server.jar. Jar activation is last.
            Files.move(staging.toPath(), file(dir, "installed.json").toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            Files.move(temp.toPath(), file(dir, "server.jar").toPath(), ATOMIC_MOVE)
        } finally { staging.delete() }
    }
}
