package dev.homedroid

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Explicit requests only. All network work stays outside the GameServers/status monitor. */
object GameCatalog {
    private val client = GameCatalogClient(::bytes)
    fun versions(software: String, force: Boolean = false) = client.versions(software, force)
    fun resolve(software: String, version: String, force: Boolean = false) = client.resolve(software, version, force)

    internal fun connection(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false; connectTimeout = 10_000; readTimeout = 15_000
        setRequestProperty("User-Agent", "Homedroid (github.com/Mr-Dyrus/homedroid)")
        setRequestProperty("Accept-Encoding", "identity")
    }
    private fun bytes(url: String): ByteArray {
        val connection = connection(url)
        val deadline = System.nanoTime() + 30_000_000_000L
        try {
            if (connection.responseCode != 200) throw IOException("Provider returned HTTP ${connection.responseCode}")
            require(connection.contentLengthLong <= GameCatalogCore.MAX_JSON) { "Provider response is too large" }
            return connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    check(System.nanoTime() < deadline) { "Provider request timed out" }
                    val n = input.read(buffer); if (n < 0) break
                    require(out.size() + n <= GameCatalogCore.MAX_JSON) { "Provider response is too large" }
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } finally { connection.disconnect() }
    }
    internal fun hash(bytes: ByteArray, algorithm: String): String =
        MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Injectable transport/clock for deterministic provider/cache tests, no Android or background timer. */
internal class GameCatalogClient(private val bytes: (String) -> ByteArray, private val clock: () -> Long = System::nanoTime) {
    private fun text(url: String) = bytes(url).also { require(it.size <= GameCatalogCore.MAX_JSON) { "Provider response is too large" } }.toString(Charsets.UTF_8)
    private data class Cached(val at: Long, val body: JSONObject)
    private val cache = LinkedHashMap<String, Cached>()
    private val ttl = 10 * 60 * 1000L
    private fun cached(key: String, force: Boolean, fetch: () -> JSONObject): JSONObject {
        synchronized(cache) { cache[key]?.takeIf { !force && clock() - it.at < ttl * 1_000_000 }?.let { return JSONObject(it.body.toString()) } }
        val body = fetch()
        synchronized(cache) {
            cache[key] = Cached(clock(), JSONObject(body.toString()))
            while (cache.size > 16) cache.remove(cache.keys.first())
        }
        return body
    }
    fun versions(software: String, force: Boolean = false): JSONObject {
        GameCatalogCore.provider(software)
        return cached(software, force) {
            val versions = when (software) {
                "paper" -> GameCatalogCore.paperVersions(text("${MinecraftCore.FILL_BASE}/projects/paper/versions"))
                "fabric" -> GameFabricCore.games(text("${GameFabricCore.META}/game"))
                else -> GameCatalogCore.vanillaVersions(text(GameCatalogCore.MANIFEST)).map { it.id }
            }
            require(versions.size <= 5000) { "Too many provider versions" }
            JSONObject().put("software", software).put("versions", JSONArray(versions)).put("cacheSeconds", ttl / 1000)
        }
    }
    fun resolve(software: String, version: String, force: Boolean = false): GameCatalogCore.Artifact {
        GameCatalogCore.provider(software); GameCatalogCore.version(version)
        if (software == "fabric") {
            val doc = cached("fabric/$version", force) {
                val vanilla = resolve("vanilla", version, force)
                val loader = GameFabricCore.stable(text("${GameFabricCore.META}/loader/$version"), true, "0.12.0")
                val installer = GameFabricCore.stable(text("${GameFabricCore.META}/installer"), false, "0.8.0")
                val url = GameFabricCore.templateUrl(installer)
                val checksum = GameFabricCore.checksum(text("$url.sha256"))
                GameCatalogCore.Artifact("fabric", version, "$loader/$installer", vanilla.javaMinimum, vanilla.java,
                    url, "SHA-256", checksum, null, loader, installer).json()
            }
            return GameCatalogCore.Artifact("fabric", version, doc.getString("build"), doc.getInt("javaMinimum"), doc.getInt("java"),
                doc.getString("url"), "SHA-256", doc.getString("checksum"), null, doc.getString("loader"), doc.getString("installer"))
        }
        // Paper's minimum and Vanilla's declared Java are authoritative, never guessed from version labels.
        if (software == "paper") {
            val doc = cached("paper/$version", force) {
                val min = GameCatalogCore.paperMinimum(text("${MinecraftCore.FILL_BASE}/projects/paper/versions/$version"), version)
                GameCatalogCore.paperLatest(version, min, text("${MinecraftCore.FILL_BASE}/projects/paper/versions/$version/builds")).json()
            }
            return GameCatalogCore.Artifact("paper", version, doc.getString("build"), doc.getInt("javaMinimum"), doc.getInt("java"),
                doc.getString("url"), doc.getString("algorithm"), doc.getString("checksum"), doc.optLong("size", -1).takeIf { it > 0 })
        }
        val doc = cached("vanilla/$version", force) {
            val entry = GameCatalogCore.vanillaVersions(text(GameCatalogCore.MANIFEST)).firstOrNull { it.id == version }
                ?: throw IllegalArgumentException("No supported Vanilla release with this version")
            val bytes = bytes(entry.url)
            require(bytes.size <= GameCatalogCore.MAX_JSON) { "Provider response is too large" }
            check(GameCatalog.hash(bytes, "SHA-1") == entry.sha1) { "Vanilla metadata checksum mismatch" }
            GameCatalogCore.vanillaArtifact(version, bytes.toString(Charsets.UTF_8)).json()
        }
        return GameCatalogCore.Artifact("vanilla", version, doc.getString("build"), doc.getInt("javaMinimum"), doc.getInt("java"),
            doc.getString("url"), doc.getString("algorithm"), doc.getString("checksum"), doc.getLong("size"))
    }
}
