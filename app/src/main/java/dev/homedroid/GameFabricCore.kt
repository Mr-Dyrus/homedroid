package dev.homedroid

import org.json.JSONArray
import java.io.File
import java.security.MessageDigest
import java.util.jar.Manifest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Fabric's documented unattended-launcher recipe, assembled from a verified Maven template. */
object GameFabricCore {
    const val META = "https://meta.fabricmc.net/v2/versions"
    private val release = Regex("[0-9]{1,4}\\.[0-9]{1,4}(?:\\.[0-9]{1,4})?")
    fun component(value: String): String = value.also { require(release.matches(it)) { "Choose a stable Fabric component version" } }
    fun games(body: String): List<String> {
        val rows = JSONArray(body); require(rows.length() <= 5000)
        return (0 until rows.length()).mapNotNull { n ->
            val row = rows.getJSONObject(n); val id = row.getString("version")
            if (row.opt("stable") == true && id.length <= 32 && MinecraftCore.isSupportedReleaseVersion(id)) id else null
        }.distinct().sortedWith { a, b -> MinecraftCore.compareVersions(b, a) }
    }
    fun stable(body: String, nested: Boolean, minimum: String): String {
        val rows = JSONArray(body); require(rows.length() <= 5000)
        val versions = (0 until rows.length()).mapNotNull { n ->
            val row = rows.getJSONObject(n).let { if (nested) it.getJSONObject("loader") else it }
            val id = row.getString("version")
            if (row.opt("stable") == true && release.matches(id) && MinecraftCore.compareVersions(id, minimum) >= 0) id else null
        }
        return versions.maxWithOrNull { a, b -> MinecraftCore.compareVersions(a, b) }
            ?: throw IllegalArgumentException("No stable unattended Fabric component is available")
    }
    fun templateUrl(installer: String): String {
        component(installer)
        return "https://maven.fabricmc.net/net/fabricmc/fabric-installer/$installer/fabric-installer-$installer-server.jar"
    }
    fun checksum(body: String): String = body.trim().lowercase().also {
        require(Regex("[a-f0-9]{64}").matches(it)) { "Fabric Maven did not return a valid SHA-256; installation refused" }
    }
    /** No extraction, code execution, injected flags or installer subprocess. Bounds also cover zip bombs. */
    fun assemble(source: File, destination: File, version: String, loader: String) {
        GameCatalogCore.version(version); component(loader)
        require(source.canonicalFile != destination.canonicalFile)
        ZipFile(source).use { zip ->
            val manifest = zip.getEntry("META-INF/MANIFEST.MF") ?: error("Fabric template has no manifest")
            val header = zip.getInputStream(manifest).use { it.readNBytesBounded(65536) }
            require(Manifest(header.inputStream()).mainAttributes.getValue("Main-Class") == "net.fabricmc.installer.ServerLauncher") { "Unexpected Fabric launcher template" }
            var total = 0L; var entries = 0
            val seen = HashSet<String>()
            destination.outputStream().use { raw ->
                ZipOutputStream(raw).use { out ->
                    val rows = zip.entries()
                    while (rows.hasMoreElements()) {
                        val entry = rows.nextElement(); val name = entry.name
                        require(++entries <= 4096 && name.length <= 512 && !name.startsWith('/') && '\\' !in name && ':' !in name && name.split('/').none { it == ".." } && seen.add(name)) { "Invalid Fabric archive" }
                        if (name == "install.properties") continue
                        require(!Regex("META-INF/[^/]+\\.(SF|RSA|DSA|EC)", RegexOption.IGNORE_CASE).matches(name)) { "Signed Fabric templates cannot be modified" }
                        out.putNextEntry(ZipEntry(name).apply { time = 0 })
                        if (!entry.isDirectory) zip.getInputStream(entry).use { input ->
                            val buffer = ByteArray(8192); var size = 0L
                            while (true) {
                                val n = input.read(buffer); if (n < 0) break
                                size += n; total += n
                                require(size <= 8L * 1024 * 1024 && total <= 64L * 1024 * 1024) { "Fabric template expands beyond its limit" }
                                out.write(buffer, 0, n)
                            }
                        }
                        out.closeEntry()
                    }
                    out.putNextEntry(ZipEntry("install.properties").apply { time = 0 })
                    out.write("fabric-loader-version=$loader\ngame-version=$version\n".toByteArray(Charsets.UTF_8)); out.closeEntry()
                    out.finish(); raw.fd.sync()
                }
            }
        }
        GameServersCore.checkJar(destination)
    }
    private fun java.io.InputStream.readNBytesBounded(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) { val n = read(buffer); if (n < 0) break; require(out.size() + n <= limit); out.write(buffer, 0, n) }
        return out.toByteArray()
    }
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(65536); while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
