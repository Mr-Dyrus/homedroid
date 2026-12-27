package dev.homedroid

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.Locale
import java.util.zip.ZipFile

/** Instance-local manual content, not a Modrinth dependency/version solver. Never executes jars. */
object GameContentCore {
    const val MAX_JAR = 64L * 1024 * 1024
    const val MAX_FILES = 128
    private val filename = Regex("[A-Za-z0-9][A-Za-z0-9._ +()\\-]{0,110}\\.jar(?:\\.disabled)?")
    data class Info(val id: String, val name: String, val version: String, val kind: String,
                    val environment: String, val depends: JSONObject) {
        fun json() = JSONObject().put("id", id).put("name", name).put("version", version)
            .put("kind", kind).put("environment", environment).put("depends", depends)
    }
    fun folder(software: String): String = when (software) {
        "paper" -> "plugins"; "fabric" -> "mods"
        else -> throw IllegalArgumentException("This server software does not support mods or plugins")
    }
    fun name(value: String): String = value.also {
        require(filename.matches(it) && !it.contains("..")) { "Use a simple .jar filename, at most 128 characters" }
    }
    /** Called only after exclusive file admission; never remove worlds/config or unknown stages. */
    fun recoverStaging(instance: File) {
        require(instance.isDirectory && !Files.isSymbolicLink(instance.toPath())) { "Invalid instance directory" }
        val entries = instance.listFiles() ?: error("Cannot list instance directory")
        require(entries.size <= 4096) { "Instance directory has too many entries" }
        entries.filter { Regex("\\.content-[A-Za-z0-9-]+\\.part").matches(it.name) }.forEach {
            val stage = GameInstallCore.file(instance, it.name)
            require(stage.isFile) { "Invalid interrupted content upload" }
            check(stage.delete()) { "Cannot clean interrupted content upload" }
        }
    }
    private fun bounded(zip: ZipFile, path: String): String? {
        val entry = zip.getEntry(path) ?: return null
        return zip.getInputStream(entry).use { input ->
            val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) { val n = input.read(buffer); if (n < 0) break; require(out.size() + n <= 256 * 1024) { "Content metadata is too large" }; out.write(buffer, 0, n) }
            out.toString("UTF-8")
        }
    }
    private fun label(raw: String, limit: Int = 160): String = raw.also {
        require(it.isNotBlank() && it.length <= limit && it.none { c -> c.isISOControl() }) { "Invalid content metadata" }
    }
    fun inspect(file: File, software: String): Info {
        require(file.length() in 1..MAX_JAR) { "Content jars must be between 1 byte and 64 MiB" }
        ZipFile(file).use { zip ->
            require(zip.size() <= 50_000) { "Too many content archive entries" }
            if (software == "fabric") {
                val doc = JSONObject(bounded(zip, "fabric.mod.json") ?: throw IllegalArgumentException("Upload a Fabric mod jar, not a plugin or Forge mod"))
                require(doc.opt("schemaVersion") == 1) { "Unsupported Fabric mod metadata schema" }
                val id = label(doc.getString("id"), 64)
                require(Regex("[a-z][a-z0-9_-]{1,63}").matches(id)) { "Invalid Fabric mod ID" }
                val environment = doc.optString("environment", "*")
                require(environment in setOf("*", "server", "client")) { "Unknown Fabric environment" }
                val deps = doc.optJSONObject("depends") ?: JSONObject()
                require(deps.length() <= 128 && deps.toString().length <= 16384) { "Too many content dependencies" }
                deps.keys().forEach { key ->
                    label(key, 128)
                    val value = deps.get(key)
                    require(value is String && value.length <= 512 || value is JSONArray && value.length() <= 32 &&
                        (0 until value.length()).all { value.opt(it) is String && value.getString(it).length <= 512 }) { "Invalid dependency constraint" }
                }
                return Info(id, label(doc.optString("name", id)), label(doc.getString("version")), "fabric", environment, deps)
            }
            require(software == "paper") { "This server software does not support mods or plugins" }
            val body = bounded(zip, "paper-plugin.yml") ?: bounded(zip, "plugin.yml")
                ?: throw IllegalArgumentException("Upload a Paper/Bukkit plugin jar")
            // Read only top-level scalar identifiers. No YAML tags/constructors, execution or config rewrite.
            fun scalar(key: String): String {
                val matches = body.lineSequence().filter { it.startsWith("$key:") }.toList()
                require(matches.size == 1) { "Missing or ambiguous plugin $key" }
                val value = matches.single().substringAfter(':').trim()
                val result = when {
                    value.startsWith('"') -> JSONArray("[$value]").getString(0)
                    value.startsWith('\'') && value.endsWith('\'') -> value.substring(1, value.length - 1).replace("''", "'")
                    else -> value.substringBefore(" #").trim().also { require(it.none { c -> c in "!&*{}[]|>" }) { "Unsupported plugin metadata scalar" } }
                }
                return label(result)
            }
            val id = scalar("name")
            return Info(id.lowercase(Locale.ROOT), id, scalar("version"), "paper", "server", JSONObject())
        }
    }
    class Store(private val instance: File, private val software: String) {
        private data class Cached(val size: Long, val time: Long, val row: JSONObject)
        private val cache = LinkedHashMap<String, Cached>()
        private fun dir(create: Boolean = false): File {
            val dir = GameInstallCore.file(instance, folder(software))
            if (create) check(dir.isDirectory || dir.mkdir()) { "Cannot create content directory" }
            require(!dir.exists() || dir.isDirectory) { "Invalid content directory" }
            return dir
        }
        private fun file(name: String, create: Boolean = false) = GameInstallCore.file(dir(create), name(name))
        private fun files(): List<File> {
            val dir = dir(); if (!dir.exists()) return emptyList()
            val files = dir.listFiles() ?: error("Cannot list content directory")
            // A bound on every directory entry prevents huge untrusted directories monopolizing a worker.
            require(files.size <= 1024) { "Content directory has too many entries" }
            return files.filter { filename.matches(it.name) && !Files.isSymbolicLink(it.toPath()) && it.isFile }.also {
                require(it.size <= MAX_FILES) { "At most $MAX_FILES content jars are supported" }
            }.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
        @Synchronized fun list(): List<JSONObject> = files().map { file ->
            val hit = cache[file.name]?.takeIf { it.size == file.length() && it.time == file.lastModified() }
            if (hit != null) return@map JSONObject(hit.row.toString())
            val row = JSONObject().put("file", file.name).put("enabled", !file.name.endsWith(".disabled")).put("size", file.length())
            try { row.put("metadata", inspect(file, software).json()) }
            catch (e: Exception) { row.put("error", (e.message ?: "Cannot inspect content").take(512)) }
            if (file.length() in 0..MAX_JAR) row.put("sha256", GameFabricCore.sha256(file))
            cache[file.name] = Cached(file.length(), file.lastModified(), row)
            while (cache.size > MAX_FILES) cache.remove(cache.keys.first())
            JSONObject(row.toString())
        }
        @Synchronized fun upload(stage: File, filename: String, commit: (() -> Unit) -> Unit = { it() }): JSONObject {
            val requested = name(filename)
            require(!requested.endsWith(".disabled")) { "Upload a .jar file; new content is disabled until enabled explicitly" }
            val info = inspect(stage, software)
            require(info.environment != "client") { "Client-only mods cannot run on a server" }
            val all = files(); require(all.size < MAX_FILES) { "Content limit reached" }
            val base = requested.lowercase(Locale.ROOT)
            require(all.none { it.name.removeSuffix(".disabled").lowercase(Locale.ROOT) == base }) { "That filename is already installed" }
            // Inventory cache is display-only; never authorize an upload using cached identities.
            require(all.none { runCatching { inspect(it, software).id }.getOrNull() == info.id }) { "That content ID is already installed" }
            val destination = file("$requested.disabled", true)
            require(!destination.exists()) { "Content destination already exists" }
            val sha256 = GameFabricCore.sha256(stage)
            commit { Files.move(stage.toPath(), destination.toPath(), ATOMIC_MOVE) }
            cache.clear()
            return JSONObject().put("file", destination.name).put("enabled", false).put("metadata", info.json()).put("sha256", sha256)
        }
        @Synchronized fun mutate(filename: String, expected: String, action: String, commit: (() -> Unit) -> Unit = { it() }) {
            require(action in setOf("enable", "disable", "delete")) { "Unknown content action" }
            require(Regex("[a-f0-9]{64}").matches(expected)) { "Refresh content before changing it" }
            val source = file(filename)
            require(source.isFile && source.length() in 0..MAX_JAR && GameFabricCore.sha256(source) == expected) { "Content changed; refresh before retrying" }
            if (action == "delete") commit { check(source.delete()) { "Cannot delete content jar" } }
            else {
                val enable = action == "enable"
                require(enable == filename.endsWith(".disabled")) { "Content already has that state" }
                if (enable) require(inspect(source, software).environment != "client") { "Client-only mods cannot run on a server" }
                val dest = file(if (enable) filename.removeSuffix(".disabled") else "$filename.disabled")
                require(files().none { it != source && it.name.equals(dest.name, ignoreCase = true) } && !dest.exists()) { "Another jar already owns that content filename" }
                commit { Files.move(source.toPath(), dest.toPath(), ATOMIC_MOVE) }
            }
            cache.clear()
        }
    }
}
