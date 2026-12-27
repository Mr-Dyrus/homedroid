package dev.homedroid

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import java.util.jar.Manifest
import java.util.zip.ZipFile

/** Android-free instance model. No Lodestone code is copied; see docs/game-servers.md. */
object GameServersCore {
    const val MAX_INSTANCES = 32
    const val MAX_JAR = 256L * 1024 * 1024
    private val idPattern = Regex("mc-[a-f0-9]{32}")

    /** A stopped label alone is not enough: shutdown cleanup may still own the files. */
    data class RunState(val state: String, val alive: Boolean) {
        val terminal: Boolean get() = state == "stopped" && !alive
    }
    /** Missing daemons can be awaiting first reconcile; never discard that start intent. */
    fun clearRequest(run: RunState?, lifecyclePending: Boolean): Boolean =
        !lifecyclePending && run?.terminal == true

    fun canEdit(requested: Boolean, run: RunState?): Boolean =
        !requested && (run == null || run.terminal)
    data class Instance(
        val id: String, val name: String, val software: String, val port: Int,
        val memoryMb: Int, val java: Int, val acceptEula: Boolean, val autoStart: Boolean,
        val restartOnCrash: Boolean,
    ) {
        val service get() = "game-$id"
        fun json() = JSONObject().put("id", id).put("name", name).put("game", "minecraft")
            .put("software", software).put("port", port).put("memoryMb", memoryMb).put("java", java)
            .put("acceptEula", acceptEula).put("autoStart", autoStart).put("restartOnCrash", restartOnCrash)
    }
    fun checkId(id: String): String { require(idPattern.matches(id)) { "Invalid game server ID" }; return id }
    fun create(body: JSONObject, others: List<Instance>, reserved: Set<Int> = emptySet()): Instance {
        require(others.size < MAX_INSTANCES) { "At most $MAX_INSTANCES game servers can be registered" }
        require(!body.has("id")) { "The server assigns instance IDs" }
        return parse(body, "mc-${UUID.randomUUID().toString().replace("-", "")}", others, reserved)
    }
    fun parse(body: JSONObject, id: String, others: List<Instance>, reserved: Set<Int> = emptySet()): Instance {
        checkId(id)
        val keys = setOf("name", "software", "port", "memoryMb", "java", "acceptEula", "autoStart", "restartOnCrash")
        require(body.keys().asSequence().all { it in keys }) { "Unknown game server setting" }
        fun text(key: String, default: String): String {
            val v = if (body.has(key)) body.get(key) else default
            require(v is String) { "$key must be text" }; return v
        }
        fun number(key: String, default: Int, range: IntRange): Int {
            val v = if (body.has(key)) body.get(key) else default
            require(v is Number && v.toDouble().isFinite() && v.toDouble() == v.toInt().toDouble() && v.toInt() in range) { "Invalid $key" }
            return v.toInt()
        }
        fun flag(key: String): Boolean {
            val v = if (body.has(key)) body.get(key) else false
            require(v is Boolean) { "$key must be true or false" }; return v
        }
        val name = text("name", "").trim()
        require(name.isNotEmpty() && name.length <= 80 && name.none { it.isISOControl() }) { "Use a server name of 1–80 characters without control characters" }
        val software = text("software", "paper")
        require(software in setOf("paper", "vanilla")) { "This milestone supports runnable Paper and Vanilla server jars" }
        val port = number("port", 25565, 1024..65535)
        require(port !in reserved && others.none { it.id != id && it.port == port }) { "Port $port is reserved or assigned to another server" }
        val java = number("java", 21, 17..25)
        require(java in setOf(17, 21, 25)) { "Choose Java 17, 21 or 25" }
        return Instance(id, name, software, port, number("memoryMb", 1024, 256..16384), java,
            flag("acceptEula"), flag("autoStart"), flag("restartOnCrash"))
    }
    fun command(line: String): String {
        require(line.isNotBlank() && line.length <= 2048 && line.none { it.isISOControl() }) { "Enter one console command, at most 2048 characters" }
        return line.trim().removePrefix("/").also { require(it.isNotBlank()) { "Enter a console command" } }
    }
    /** Values, not user-built shell fragments. Each instance has its own working directory. */
    fun argv(i: Instance) = listOf("/usr/lib/jvm/java-${i.java}-openjdk/bin/java", "-XX:-UseContainerSupport", "-XX:-UsePerfData",
        "-Xms128M", "-Xmx${i.memoryMb}M", "-jar", "server.jar", "--nogui", "--port", i.port.toString())

    /** Validate a runnable jar without extracting or executing it. Still executable, trusted-admin input. */
    fun checkJar(file: File) {
        require(file.length() in 1..MAX_JAR) { "Server jars must be between 1 byte and 256 MB" }
        try {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("META-INF/MANIFEST.MF") ?: throw IllegalArgumentException("The jar has no manifest")
                val bytes = ByteArray(65537)
                val size = zip.getInputStream(entry).use { input ->
                    var n = 0
                    while (n < bytes.size) { val read = input.read(bytes, n, bytes.size - n); if (read < 0) break; n += read }
                    n
                }
                require(size <= 65536) { "Jar manifest is too large" }
                val main = Manifest(bytes.inputStream(0, size)).mainAttributes.getValue("Main-Class")
                require(!main.isNullOrBlank()) { "Upload a runnable server jar with a Main-Class" }
            }
        } catch (e: java.util.zip.ZipException) {
            throw IllegalArgumentException("Upload a valid runnable jar archive", e)
        }
    }

    class Store(private val root: File) {
        private val registry get() = child("instances.json")
        private fun child(name: String): File {
            require(!Files.isSymbolicLink(root.toPath())) { "Game server storage cannot be a symbolic link" }
            val file = File(root, name)
            require(!Files.isSymbolicLink(file.toPath()) && file.canonicalFile.parentFile == root.canonicalFile) { "Invalid game server storage path" }
            return file
        }
        @Synchronized fun all(): List<Instance> {
            if (!registry.exists()) return emptyList()
            if (registry.length() > 256 * 1024) throw IOException("Game server registry is too large")
            val doc = JSONObject(registry.readText())
            require(doc.getInt("schema") == 1) { "Unsupported game server registry schema" }
            val array = doc.getJSONArray("instances")
            require(array.length() <= MAX_INSTANCES) { "Too many game servers" }
            val result = mutableListOf<Instance>()
            for (n in 0 until array.length()) {
                val row = array.getJSONObject(n)
                val id = row.getString("id")
                require(result.none { it.id == id }) { "Duplicate game server ID" }
                require(row.getString("game") == "minecraft") { "Unsupported game" }
                val settings = JSONObject(row.toString()).apply { remove("id"); remove("game") }
                result += parse(settings, id, result)
            }
            return result
        }
        @Synchronized fun save(instances: List<Instance>) {
            require(instances.size <= MAX_INSTANCES && instances.map { it.id }.toSet().size == instances.size) { "Invalid game server registry" }
            instances.forEach { i -> parse(JSONObject(i.json().toString()).apply { remove("id"); remove("game") }, i.id, instances) }
            check(root.isDirectory || root.mkdirs()) { "Cannot create game server storage" }
            val destination = registry
            val temp = File.createTempFile(".registry-", ".part", root)
            try {
                temp.outputStream().use { out ->
                    out.write(JSONObject().put("schema", 1).put("instances", JSONArray(instances.map { it.json() })).toString().toByteArray(Charsets.UTF_8))
                    out.fd.sync()
                }
                Files.move(temp.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally { temp.delete() }
        }
        fun dir(id: String): File = child(checkId(id))
        fun jar(id: String): File {
            val dir = dir(id)
            val file = File(dir, "server.jar")
            require(!Files.isSymbolicLink(file.toPath()) && file.canonicalFile.parentFile == dir.canonicalFile) { "Invalid server jar path" }
            return file
        }
        fun prepare(i: Instance) {
            val dir = dir(i.id)
            check(dir.isDirectory || dir.mkdirs()) { "Cannot create instance storage" }
            // Rewrite only the managed EULA file, never the user's properties/world files.
            val eula = File(dir, "eula.txt")
            require(!Files.isSymbolicLink(eula.toPath())) { "Invalid EULA file path" }
            eula.writeText("# https://aka.ms/MinecraftEULA\neula=${i.acceptEula}\n")
        }
    }
}
