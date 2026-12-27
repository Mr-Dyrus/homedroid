package dev.homedroid

import org.json.JSONObject
import org.json.JSONArray
import java.net.URI

/** Provider data only, never shell fragments or a promise that a world can be downgraded. */
object GameCatalogCore {
    const val MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    const val MAX_JSON = 2 * 1024 * 1024
    val providers = setOf("paper", "vanilla", "fabric")
    data class VanillaVersion(val id: String, val url: String, val sha1: String)
    data class Artifact(val software: String, val version: String, val build: String, val javaMinimum: Int,
                        val java: Int, val url: String, val algorithm: String, val checksum: String, val size: Long?, val loader: String? = null, val installer: String? = null) {
        fun json() = JSONObject().put("software", software).put("version", version).put("build", build)
            .put("javaMinimum", javaMinimum).put("java", java).put("url", url).put("algorithm", algorithm)
            .put("checksum", checksum).put("size", size ?: JSONObject.NULL)
            .put("loader", loader ?: JSONObject.NULL).put("installer", installer ?: JSONObject.NULL)
    }
    fun provider(value: String): String = value.also { require(it in providers) { "Unsupported server provider" } }
    fun version(value: String): String = value.also {
        require(it.length <= 32 && MinecraftCore.isSupportedReleaseVersion(it)) { "Choose a supported Minecraft release" }
    }
    fun javaFor(minimum: Int): Int {
        require(minimum in 17..25) { "This server requires an unsupported Java runtime ($minimum)" }
        return listOf(17, 21, 25).first { it >= minimum }
    }
    fun compatible(selected: Int, minimum: Int) = selected in setOf(17, 21, 25) && selected >= minimum && minimum in 17..25
    private fun digest(value: String, length: Int): String = value.also {
        require(Regex("[a-f0-9]{$length}").matches(it)) { "Invalid provider checksum" }
    }
    /** Exact hosts and content-addressed paths; no redirects, user info, ports, queries or fragments. */
    fun trustedUrl(value: String, host: String, path: Regex): String {
        val uri = URI(value)
        require(uri.scheme == "https" && uri.host == host && uri.rawAuthority == host &&
            uri.rawQuery == null && uri.rawFragment == null && path.matches(uri.rawPath ?: "")) { "Unexpected provider URL" }
        return value
    }
    fun vanillaVersions(body: String): List<VanillaVersion> {
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_JSON) { "Provider response is too large" }
        val rows = JSONObject(body).getJSONArray("versions")
        require(rows.length() <= 5000) { "Too many provider versions" }
        val result = mutableListOf<VanillaVersion>()
        val ids = HashSet<String>()
        for (n in 0 until rows.length()) {
            val row = rows.getJSONObject(n)
            val id = row.getString("id")
            if (row.getString("type") != "release" || !MinecraftCore.isSupportedReleaseVersion(id)) continue
            require(ids.add(id)) { "Duplicate provider version" }
            val sha = digest(row.getString("sha1"), 40)
            val url = trustedUrl(row.getString("url"), "piston-meta.mojang.com", Regex("/v1/packages/$sha/[A-Za-z0-9._-]+\\.json"))
            result += VanillaVersion(id, url, sha)
        }
        return result.sortedWith { a, b -> MinecraftCore.compareVersions(b.id, a.id) }
    }
    fun vanillaArtifact(expected: String, body: String): Artifact {
        version(expected)
        val doc = JSONObject(body)
        require(doc.getString("id") == expected && doc.getString("type") == "release") { "Provider version mismatch" }
        val runtime = doc.getJSONObject("javaVersion").get("majorVersion")
        require(runtime is Number && runtime.toDouble() == runtime.toInt().toDouble()) { "Invalid Java requirement" }
        val minimum = runtime.toInt()
        val java = javaFor(minimum)
        val server = doc.getJSONObject("downloads").getJSONObject("server")
        val sha = digest(server.getString("sha1"), 40)
        val bytes = server.get("size")
        require(bytes is Number && bytes.toDouble() == bytes.toLong().toDouble() && bytes.toLong() in 1..GameServersCore.MAX_JAR) { "Invalid server download size" }
        val url = trustedUrl(server.getString("url"), "piston-data.mojang.com", Regex("/v1/objects/$sha/server\\.jar"))
        return Artifact("vanilla", expected, expected, minimum, java, url, "SHA-1", sha, bytes.toLong())
    }
    fun paperVersions(body: String): List<String> {
        val rows = JSONObject(body).getJSONArray("versions")
        require(rows.length() <= 5000) { "Too many Paper versions" }
        val ids = LinkedHashSet<String>()
        for (n in 0 until rows.length()) {
            val id = rows.getJSONObject(n).getJSONObject("version").getString("id")
            if (MinecraftCore.isSupportedReleaseVersion(id)) ids += id
        }
        return ids.sortedWith { a, b -> MinecraftCore.compareVersions(b, a) }
    }
    fun paperLatest(version: String, minimum: Int, body: String): Artifact {
        val rows = JSONArray(body)
        require(rows.length() <= 5000) { "Too many Paper builds" }
        var selected: JSONObject? = null
        var highest = 0
        for (n in 0 until rows.length()) {
            val row = rows.getJSONObject(n)
            if (!row.getString("channel").equals("stable", ignoreCase = true)) continue
            val id = row.get("id")
            require(id is Number && id.toDouble() == id.toInt().toDouble() && id.toInt() > 0) { "Invalid Paper build ID" }
            if (id.toInt() > highest) { selected = row; highest = id.toInt() }
        }
        require(selected != null) { "No stable Paper build is available for this release" }
        return paperArtifact(version, minimum, selected.toString())
    }
    fun paperMinimum(body: String, expected: String): Int {
        val meta = JSONObject(body).getJSONObject("version")
        require(meta.getString("id") == expected) { "Paper version metadata mismatch" }
        val value = meta.getJSONObject("java").getJSONObject("version").get("minimum")
        require(value is Number && value.toDouble() == value.toInt().toDouble()) { "Invalid Paper Java requirement" }
        javaFor(value.toInt())
        return value.toInt()
    }
    fun paperArtifact(version: String, minimum: Int, body: String): Artifact {
        javaFor(minimum) // Do not infer compatibility for older Java 8/16 releases.
        val id = JSONObject(body).get("id")
        require(id is Number && id.toDouble() == id.toInt().toDouble() && id.toInt() > 0) { "Invalid Paper build ID" }
        val build = MinecraftCore.parseBuild(GameCatalogCore.version(version), minimum, body)
        val download = JSONObject(body).getJSONObject("downloads").getJSONObject("server:default")
        val size = if (download.has("size")) {
            val value = download.get("size")
            require(value is Number && value.toDouble() == value.toLong().toDouble() && value.toLong() in 1..GameServersCore.MAX_JAR) { "Invalid Paper download size" }
            value.toLong()
        } else null
        return Artifact("paper", version, build.build.toString(), minimum, build.javaMajor, build.downloadUrl,
            "SHA-256", build.sha256, size)
    }
}
