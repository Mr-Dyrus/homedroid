package dev.homedroid

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Native manager: one registry, independent directories and existing Supervisor daemons. */
class GameServers private constructor(private val ctx: Context) {
    private val paths = Paths(ctx)
    private val store = GameServersCore.Store(File(paths.root, "game-servers"))
    private val alpine = Alpine(ctx, paths)
    private var session: GameSessionCore? = null
    private var pending: String? = null
    private var fileTarget: String? = null
    private val contentStores = LinkedHashMap<String, Pair<String, GameContentCore.Store>>()
    private fun contentStore(i: GameServersCore.Instance): GameContentCore.Store {
        GameContentCore.folder(i.software)
        return contentStores[i.id]?.takeIf { it.first == i.software }?.second
            ?: GameContentCore.Store(store.dir(i.id), i.software).also { contentStores[i.id] = i.software to it }
    }
    private val operations = GameOperationsCore.Tracker()
    // Protect the old terminal daemon until the queued lifecycle job has reconciled its replacement.
    private var lifecycleTarget: String? = null
    private var pendingOperationId: String? = null
    /** A new Android foreground-service session starts only opted-in instances. */
    @Synchronized fun beginSession() {
        val autostart = store.all().filter { it.autoStart && it.id != fileTarget }.map { it.id }.toSet()
        val state = session ?: GameSessionCore(autostart).also { session = it }
        state.begin(autostart, ServerService.supervisor)
        operations.abandonQueued("The previous Homedroid service session ended before this operation started")?.let(::releaseOperation)
    }
    private fun intent(): GameSessionCore = session ?: GameSessionCore(store.all().filter { it.autoStart && it.id != fileTarget }.map { it.id }.toSet()).also { session = it }
    /** Call only while holding this manager's monitor; never acquire Supervisor's monitor here. */
    private fun requested(): Set<String> {
        val owner = ServerService.supervisor
        val runs = owner?.daemons.orEmpty().filter { it.spec.name.startsWith("game-mc-") }
            .associate { it.spec.name.removePrefix("game-") to runState(it)!! }
        return intent().requested(owner, runs, lifecycleTarget)
    }
    private fun releaseOperation(id: String) {
        if (pendingOperationId == id) { pending = null; lifecycleTarget = null; pendingOperationId = null }
    }
    private fun runState(d: Supervisor.Daemon?): GameServersCore.RunState? =
        d?.let { GameServersCore.RunState(it.state.name.lowercase(), it.isAlive()) }
    private fun instance(id: String): GameServersCore.Instance {
        GameServersCore.checkId(id)
        return store.all().firstOrNull { it.id == id } ?: throw Missing()
    }
    private class Missing : IllegalArgumentException("No such game server")
    private class Conflict(message: String) : IllegalStateException(message)
    private fun available() { if (pending != null) throw Conflict("A game server operation is already queued or running") }
    private fun daemon(i: GameServersCore.Instance) = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == i.service }
    private fun stopped(i: GameServersCore.Instance) {
        if (!GameServersCore.canEdit(i.id in requested(), runState(daemon(i)))) throw Conflict("Stop this server before changing its files or settings")
    }
    private fun reserved(): Set<Int> {
        val cfg = Config(ctx)
        return PortForwardCore.BUILTIN_PORTS + setOf(cfg.dashboardPort, cfg.sshPort, cfg.webPort, Terminal.port(cfg.sshPort), ClusterState.PORT) +
            Apps(ctx, paths).installed().flatMap { listOfNotNull(it.port, it.gate?.internalPort) } +
            File(paths.root, "port-forwards.json").let { if (it.exists()) PortForwardCore.load(it.readText()).map { rule -> rule.listenPort } else emptyList() }
    }
    private fun javaReady(major: Int) = File(alpine.root, "usr/lib/jvm/java-$major-openjdk/bin/java").isFile
    private fun row(i: GameServersCore.Instance): JSONObject {
        val isRequested = i.id in requested()
        val d = daemon(i)
        val run = runState(d)
        return i.json().put("hasJar", store.jar(i.id).isFile).put("javaReady", javaReady(i.java))
            .put("requested", isRequested).put("state", run?.state ?: "stopped")
            .put("canEdit", GameServersCore.canEdit(isRequested, run))
            .put("readiness", d?.readiness?.status?.name?.lowercase() ?: "inactive")
            .put("installed", GameInstallCore.installed(store.dir(i.id)) ?: JSONObject.NULL)
            .put("operation", operations.latest(i.id)?.json() ?: JSONObject.NULL)
    }
    @Synchronized fun ports(): Set<Int> = store.all().map { it.port }.toSet()
    @Synchronized fun specs(): List<Spec> {
        val ids = requested()
        return store.all().filter { it.id != fileTarget && it.id in ids && it.acceptEula && store.jar(it.id).isFile && javaReady(it.java) }.map { i ->
            // The bind destination must exist even when Java was installed by a different module.
            val mount = File(alpine.root, "srv/game")
            check(mount.isDirectory || mount.mkdirs()) { "Cannot prepare the game server mount" }
            Spec(i.service, alpine.daemonCommand(i.service, GameServersCore.argv(i), binds = listOf(store.dir(i.id).path to "/srv/game"), workdir = "/srv/game"),
                alpine.processEnv(), interactive = true, stopCommand = "stop", stopGraceMs = 30_000, restartOnExit = i.restartOnCrash, readiness = ReadinessCore.Mode.MINECRAFT)
        }
    }
    fun handle(r: Request, seg: List<String>): Response = try {
        when {
            seg.size in 2..3 && seg[0] == "catalog" && r.method == "GET" -> {
                val software = GameCatalogCore.provider(seg[1])
                if (seg.size == 3) GameCatalogCore.version(seg[2])
                try {
                    Response.json(if (seg.size == 2) GameCatalog.versions(software, r.query["refresh"] == "1")
                        else GameCatalog.resolve(software, seg[2], r.query["refresh"] == "1").json())
                } catch (e: Exception) { Response.error(502, e.message ?: "Server provider unavailable") }
            }
            seg.size == 2 && seg[1] == "content" && r.method == "GET" -> {
                val contents = synchronized(this) { contentStore(instance(seg[0])) }
                Response.json(JSONObject().put("items", JSONArray(contents.list())))
            }
            seg.size == 2 && seg[1] == "content" && r.method in setOf("POST", "PUT") -> content(r, seg[0])
            seg.size == 2 && seg[1] == "install" && r.method == "POST" -> install(r, seg[0])
            seg.isEmpty() && r.method == "GET" -> synchronized(this) {
                Response.json(JSONObject().put("schema", 1).put("address", Device.dashboardIpv4(ctx) ?: JSONObject.NULL).put("instances", JSONArray(store.all().map(::row)))
                    .put("pending", pending ?: JSONObject.NULL)
                    .put("operation", (operations.current() ?: operations.recent().firstOrNull())?.json() ?: JSONObject.NULL).put("job", JSONObject().put("running", Jobs.running).put("title", Jobs.title ?: "").put("error", Jobs.error ?: JSONObject.NULL)))
            }
            seg.size == 3 && seg[0] == "operations" && seg[2] == "cancel" && r.method == "POST" -> synchronized(this) {
                require(Regex("op-[a-f0-9]{32}").matches(seg[1])) { "Invalid game operation ID" }
                if (!operations.cancel(seg[1])) throw Conflict("Only a queued operation can be cancelled")
                Response.json(JSONObject().put("operation", operations.current()!!.json()))
            }
            seg.isEmpty() && r.method == "POST" -> synchronized(this) {
                available()
                val all = store.all()
                requested() // Capture boot autostart before adding a new, not-yet-provisioned instance.
                val i = GameServersCore.create(r.json(8192), all, reserved())
                store.prepare(i); store.save(all + i)
                Response.json(row(i))
            }
            seg == listOf("runtime") && r.method == "POST" -> {
                val body = r.json(1024)
                val value = body.opt("java")
                require(body.length() == 1 && value is Number && value.toDouble() == value.toInt().toDouble()) { "Choose Java 17, 21 or 25" }
                val major = value.toInt()
                require(major in setOf(17, 21, 25)) { "Choose Java 17, 21 or 25" }
                queue(GameOperationsCore.Kind.RUNTIME, "Install Java $major", java = major) {
                    alpine.ensure(Jobs::line)
                    check(alpine.run("apk add --no-cache openjdk$major-jre-headless ca-certificates", Jobs::line) == 0) { "Java installation failed" }
                    check(javaReady(major)) { "Java executable was not installed" }
                }
            }
            seg.size == 1 && r.method == "PUT" -> synchronized(this) {
                available(); val old = instance(seg[0]); stopped(old)
                val body = old.json().apply { remove("id"); remove("game") }
                val patch = r.json(8192)
                patch.keys().forEach { key -> body.put(key, patch.get(key)) }
                val next = GameServersCore.parse(body, old.id, store.all(), reserved())
                if (store.jar(old.id).isFile) require(old.software == next.software) { "Server software cannot change while a jar is installed" }
                GameInstallCore.installed(store.dir(old.id))?.let { meta ->
                    require(GameCatalogCore.compatible(next.java, meta.getInt("javaMinimum"))) { "Selected Java is below the installed server requirement" }
                }
                store.prepare(next); store.save(store.all().map { if (it.id == next.id) next else it })
                Response.json(row(next))
            }
            seg.size == 1 && r.method == "DELETE" -> synchronized(this) {
                available(); val i = instance(seg[0]); stopped(i)
                require(r.query["confirm"] == i.id) { "Confirm the instance ID" }
                // Retain files, including the world. Destructive deletion/import comes with the recovery milestone.
                store.save(store.all().filterNot { it.id == i.id }); intent().stop(i.id); operations.forget(i.id); contentStores.remove(i.id)
                Response.ok()
            }
            seg.size == 2 && seg[1] == "jar" && r.method == "POST" -> upload(r, seg[0])
            seg.size == 2 && seg[1] == "console" && r.method == "GET" -> synchronized(this) {
                val i = instance(seg[0])
                val lines = daemon(i)?.log?.tail(200) ?: if (LogStore.memoryOnly) emptyList() else LogRing.lastLines(File(paths.logs, "${i.service}.log"), 200)
                Response.json(JSONObject().put("lines", JSONArray(lines)))
            }
            seg.size == 2 && seg[1] == "console" && r.method == "POST" -> synchronized(this) {
                val i = instance(seg[0]); val line = GameServersCore.command(r.json(8192).getString("command"))
                if (daemon(i)?.sendCommand(line) != true) throw Conflict("The server console is not running")
                Response.ok()
            }
            seg.size == 2 && seg[1] in setOf("start", "stop", "restart") && r.method == "POST" -> {
                val id = seg[0]; val action = seg[1]
                synchronized(this) { instance(id) }
                queue(GameOperationsCore.Kind.valueOf(action.uppercase()), "$action Minecraft server", lifecycleId = id) { owner ->
                    val i = synchronized(this) {
                        check(ServerService.gameSession() === owner) { "The Homedroid service session ended" }
                        val current = instance(id)
                        if (action != "stop") {
                            check(current.acceptEula) { "Accept the Minecraft EULA first" }
                            check(store.jar(id).isFile) { "Upload a runnable server jar first" }
                            GameInstallCore.installed(store.dir(id))?.let { meta ->
                                check(meta.getString("software") == current.software && GameCatalogCore.compatible(current.java, meta.getInt("javaMinimum"))) { "Installed server and Java settings are incompatible" }
                            }
                            check(javaReady(current.java)) { "Install Java ${current.java} first" }
                            check(current.port !in reserved()) { "The game port conflicts with another Homedroid service" }
                            val otherRunning = daemon(current)?.isAlive() == true
                            if (!otherRunning) ServerSocket().use { it.reuseAddress = false; it.bind(InetSocketAddress(current.port)) }
                            store.prepare(current)
                            intent().want(id)
                        } else intent().stop(id)
                        current
                    }
                    ServerService.reconcileGameServers(if (action == "restart" || action == "start") setOf(i.service) else emptySet(), owner)
                }
            }
            else -> Response.error(404, "No such game server endpoint")
        }
    } catch (e: Missing) { Response.error(404, e.message!!) }
      catch (e: Conflict) { Response.error(409, e.message!!) }
      catch (e: IllegalArgumentException) { Response.error(400, e.message ?: "Invalid game server request") }
      catch (e: org.json.JSONException) { Response.error(400, "Invalid game server request") }
      catch (e: IOException) { Response.error(500, e.message ?: "Game server storage failed") }

    private fun install(r: Request, id: String): Response {
        val body = r.json(2048)
        require(body.length() in 2..3 && body.keys().asSequence().all { it in setOf("version", "checksum", "build") } && body.opt("version") is String && body.opt("checksum") is String) { "Choose a Minecraft release and its checksum" }
        val version = GameCatalogCore.version(body.getString("version"))
        val expected = body.getString("checksum")
        require(Regex("[a-f0-9]{40}|[a-f0-9]{64}").matches(expected)) { "Invalid release checksum" }
        synchronized(this) {
            available(); val i = instance(id); stopped(i)
            require(i.acceptEula) { "Accept the Minecraft EULA first" }
            GameInstallCore.firstInstall(store.dir(id))
            return queue(GameOperationsCore.Kind.INSTALL, "Install Minecraft server", lifecycleId = id) { owner ->
                val current = synchronized(this) { instance(id).also { stopped(it) } }
                val artifact = GameCatalog.resolve(current.software, version)
                require(artifact.checksum == expected && (current.software != "fabric" || body.opt("build") == artifact.build)) { "Provider build changed; refresh and review the release before installing" }
                require(GameCatalogCore.compatible(current.java, artifact.javaMinimum)) { "Select Java ${artifact.java} or newer before installing this release" }
                val dir = store.dir(id)
                GameInstallCore.recover(dir)
                check(dir.usableSpace > GameServersCore.MAX_JAR + (128L shl 20)) { "Not enough free space for a server download" }
                val temp = File.createTempFile(".game-download-", ".part", dir)
                val connection = GameCatalog.connection(artifact.url)
                try {
                    check(connection.responseCode == 200) { "Server download returned HTTP ${connection.responseCode}; redirects are not followed" }
                    require(connection.contentLengthLong <= GameServersCore.MAX_JAR) { "Server download is too large" }
                    val total = artifact.size ?: connection.contentLengthLong.takeIf { it > 0 }
                    val operationId = synchronized(this) { pendingOperationId!! }
                    Jobs.line("Downloading ${artifact.software} ${artifact.version} (${artifact.build})")
                    connection.inputStream.use { input -> temp.outputStream().use { out ->
                        GameInstallCore.copyVerified(input, out, artifact) { bytes -> operations.progress(operationId, bytes, total) }
                        out.fd.sync()
                    } }
                    if (artifact.software == "fabric") {
                        val configured = File.createTempFile(".game-download-", ".part", dir)
                        try {
                            GameFabricCore.assemble(temp, configured, artifact.version, artifact.loader!!)
                            Files.move(configured.toPath(), temp.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                        } finally { configured.delete() }
                    }
                    val configuredSha256 = if (artifact.software == "fabric") GameFabricCore.sha256(temp) else null
                    synchronized(this) {
                        check(ServerService.gameSession() === owner) { "The Homedroid service session ended" }
                        stopped(instance(id))
                        GameInstallCore.activate(dir, temp, artifact, configuredSha256)
                    }
                    Jobs.line("Verified server installed. Install Java if needed, then start explicitly.")
                } finally { connection.disconnect(); temp.delete() }
            }
        }
    }

    /** Reserve mutations briefly, then stream/hash outside the status monitor. */
    private fun content(r: Request, id: String): Response {
        if (r.method == "POST" && r.length !in 1..GameContentCore.MAX_JAR) return Response.error(413, "Content jars must be between 1 byte and 64 MiB")
        val body = if (r.method == "PUT") r.json(2048) else null
        if (body != null) require(body.length() == 3 && body.opt("file") is String && body.opt("sha256") is String && body.opt("action") is String) { "Choose a content file, revision and action" }
        val filename = if (body != null) body.getString("file") else r.query["name"] ?: throw IllegalArgumentException("Choose a content filename")
        GameContentCore.name(filename)
        val owner = ServerService.gameSession() ?: throw Conflict("Start Homedroid before managing game content")
        val contents = synchronized(this) {
            available(); val i = instance(id); stopped(i)
            require(store.jar(id).isFile) { "Install the server before adding content" }
            if (r.method == "POST" && paths.root.usableSpace < r.length + (128L shl 20)) return Response.error(507, "Not enough free space")
            contentStore(i).also { pending = "Manage game content"; fileTarget = id }
        }
        var temp: File? = null
        try {
            if (body == null) {
                GameContentCore.recoverStaging(store.dir(id))
                temp = File.createTempFile(".content-", ".part", store.dir(id))
                val complete = temp.outputStream().use { out -> val ok = r.bodyTo(out); out.fd.sync(); ok }
                require(complete && temp.length() == r.length) { "The upload was cut off" }
            }
            val commit: (() -> Unit) -> Unit = { action -> synchronized(this) {
                if (ServerService.gameSession() !== owner) throw Conflict("The Homedroid service session ended")
                stopped(instance(id)); action()
            } }
            if (body == null) return Response.json(contents.upload(temp!!, filename, commit))
            contents.mutate(filename, body.getString("sha256"), body.getString("action"), commit)
            return Response.ok()
        } finally {
            temp?.delete()
            synchronized(this) { pending = null; fileTarget = null }
        }
    }

    private fun queue(kind: GameOperationsCore.Kind, title: String, lifecycleId: String? = null, java: Int? = null, work: (Any) -> Unit): Response = synchronized(this) {
        available()
        val op = operations.enqueue(kind, lifecycleId, java)
        pending = title; lifecycleTarget = lifecycleId; pendingOperationId = op.id
        val owner = ServerService.gameSession()
        val submitted = if (owner == null) null else ServerService.submitJob {
            val claimed = synchronized(this) {
                operations.claim(op.id).also { started ->
                    if (!started) releaseOperation(op.id)
                }
            }
            // Cancelled jobs do not touch global Jobs or interrupt a preceding install/daemon.
            if (claimed) {
                var error: String? = null
                var began = false
                try {
                    check(ServerService.gameSession() === owner) { "The Homedroid service session ended" }
                    began = true; Jobs.begin(title); work(owner)
                    check(ServerService.gameSession() === owner) { "The Homedroid service session ended during this operation" }
                } catch (e: Exception) { error = e.message ?: "Game server operation failed" }
                finally {
                    try { if (began) Jobs.finish(error) }
                    finally { synchronized(this) { operations.finish(op.id, error); releaseOperation(op.id) } }
                }
            }
        }
        if (submitted == null) {
            operations.finish(op.id, "Start Homedroid before managing game servers")
            releaseOperation(op.id)
            throw Conflict("Start Homedroid before managing game servers")
        }
        Response.json(JSONObject().put("queued", true).put("operation", op.json()))
    }
    private fun upload(r: Request, id: String): Response {
        if (r.length !in 1..GameServersCore.MAX_JAR) return Response.error(413, "Server jars must be between 1 byte and 256 MB")
        val owner = ServerService.gameSession() ?: throw Conflict("Start Homedroid before uploading game jars")
        val dir = synchronized(this) {
            available(); val i = instance(id); stopped(i)
            if (paths.root.usableSpace < r.length + (128L shl 20)) return Response.error(507, "Not enough free space")
            pending = "Upload server jar"; fileTarget = id; store.dir(id)
        }
        var temp: File? = null
        try {
            temp = File.createTempFile(".server-", ".part", dir)
            val complete = temp.outputStream().use { out -> val ok = r.bodyTo(out); out.fd.sync(); ok }
            require(complete && temp.length() == r.length) { "The upload was cut off" }
            GameServersCore.checkJar(temp)
            synchronized(this) {
                if (ServerService.gameSession() !== owner) throw Conflict("The Homedroid service session ended")
                stopped(instance(id))
                GameInstallCore.clearMetadata(dir) // Manual replacement has unknown version/provenance.
                Files.move(temp.toPath(), store.jar(id).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            }
            return Response.ok()
        } finally { temp?.delete(); synchronized(this) { pending = null; fileTarget = null } }
    }
    companion object {
        @Volatile private var shared: GameServers? = null
        fun get(ctx: Context): GameServers = shared ?: synchronized(this) { shared ?: GameServers(ctx.applicationContext).also { shared = it } }
    }
}
