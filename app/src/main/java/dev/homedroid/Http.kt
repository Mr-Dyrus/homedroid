package dev.homedroid

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors

class Request(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    /** Request body, read on demand so uploads can stream it with [bodyTo] instead. */
    private val input: InputStream,
    val length: Long,
    val remote: String,
    /** On the cluster port: the SHA-256 fingerprint of the certificate the other phone presented. */
    val peer: String? = null,
    /** The request target as sent (path and query, not decoded), for proxies that pass it on. */
    val target: String = path,
    val version: String = "HTTP/1.1",
) {
    /** True when this is the phone's own control panel; see [LoopbackTrustCore]. */
    val panel: Boolean by lazy { LoopbackTrustCore.isPanel(remote, cookie(LoopbackTrustCore.PANEL_COOKIE)) }

    /**
     * The per-client rate-limit key; see [LoopbackTrustCore.clientKey]. Cf-Connecting-Ip only
     * splits loopback traffic into buckets and is never a trusted identity.
     */
    val client: String by lazy { LoopbackTrustCore.clientKey(remote, panel, headers["cf-connecting-ip"]) }

    // The owning HTTP socket supplies a hard deadline, including a read that blocks.
    internal var bodyDeadline: ((Long) -> AutoCloseable)? = null
    private var consumed = false

    private var bodyBytes: ByteArray? = null

    val body: ByteArray get() = bodyUpTo(MAX_BODY)

    /**
     * The whole body, at most [max] bytes (and never more than 1 MiB), within a total deadline of
     * [BODY_BASE_SECONDS] plus time for the size at a slow-but-honest 32 KiB/s. A client that
     * claims a big body and trickles it in is dropped instead of holding a worker for hours;
     * routes that run before authentication pass a small [max] (see [PRE_AUTH_BODY]).
     */
    fun bodyUpTo(max: Int): ByteArray {
        bodyBytes?.let { return it }
        if (length !in 0..minOf(max, MAX_BODY).toLong()) throw PayloadTooLarge()
        consume()
        return withinBodyDeadline {
            val b = ByteArray(length.toInt())
            var read = 0
            while (read < b.size) {
                it()
                val n = input.read(b, read, b.size - read)
                it()
                if (n < 0) throw IOException("truncated body")
                read += n
            }
            bodyBytes = b
            b
        }
    }

    /** Streams with a total deadline (10 s + size at 32 KiB/s), not just a per-read timeout. */
    fun bodyTo(out: OutputStream): Boolean {
        if (length < 0) throw IOException("invalid body length")
        consume()
        return withinBodyDeadline { checkDeadline ->
            val buf = ByteArray(1 shl 16)
            var left = length
            while (left > 0) {
                checkDeadline()
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                checkDeadline()
                if (n < 0) return@withinBodyDeadline false
                out.write(buf, 0, n)
                left -= n
            }
            true
        }
    }

    private fun <T> withinBodyDeadline(block: (() -> Unit) -> T): T {
        val started = System.nanoTime()
        val budget = TimeUnit.SECONDS.toNanos(BODY_BASE_SECONDS + length / (32 * 1024))
        val lease = bodyDeadline?.invoke(budget)
        try {
            return block { if (System.nanoTime() - started > budget) throw IOException("body timed out") }
        } finally { lease?.close() }
    }

    private fun consume() {
        check(!consumed) { "body already read" }
        consumed = true
    }

    fun json(max: Int = MAX_BODY) = bodyUpTo(max).let { SafeJson.parse(if (it.isEmpty()) "{}" else String(it)) }

    fun cookie(name: String): String? = headers["cookie"]?.split(';')
        ?.map { it.trim().split('=', limit = 2) }
        ?.firstOrNull { it.size == 2 && it[0] == name }?.get(1)
}

class Response(
    val status: Int,
    val body: ByteArray,
    val contentType: String = "application/json",
    val headers: Map<String, String> = emptyMap(),
    /** Streams the body instead of [body]: [length] bytes, or until the connection closes if null. */
    val stream: ((OutputStream) -> Unit)? = null,
    val length: Long? = null,
    /** For status 101: takes over the connection (a WebSocket) once the headers are sent. */
    val upgrade: ((InputStream, OutputStream) -> Unit)? = null,
    /** Rechecked while a terminal is open, including while the connection is idle. */
    val upgradeAuthorized: (() -> Boolean)? = null,
    /** Desktop streams use chunked framing and a revocable socket lease. */
    val chunked: Boolean = false,
    val streamAuthorized: (() -> Boolean)? = null,
    /** Runs even when sending headers fails, releasing pre-reserved stream slots. */
    val onClose: (() -> Unit)? = null,
    /**
     * Writes the whole response itself, status line included, and may keep reading the client
     * (a proxied WebSocket). [status], [body] and [headers] are then unused. See [AppGate].
     */
    val raw: ((Socket, InputStream, OutputStream) -> Unit)? = null,
) {
    /** This response with [more] headers added. */
    fun withHeaders(more: Map<String, String>) = Response(status, body, contentType, headers + more, stream, length,
        upgrade, upgradeAuthorized, chunked, streamAuthorized, onClose, raw)

    companion object {
        fun json(o: Any, status: Int = 200, headers: Map<String, String> = emptyMap()) =
            Response(status, o.toString().toByteArray(), headers = headers)

        fun error(status: Int, message: String) = json(JSONObject().put("error", message), status)

        fun ok() = json(JSONObject().put("ok", true))
    }
}

/**
 * Minimal HTTP/1.1 server for the dashboard: one short-lived thread per connection, one
 * request per connection. Enough for a handful of users on a LAN, with no dependencies.
 */
class Http(
    private val port: Int,
    /** With TLS (the cluster port), clients must present a certificate; see [ClusterTls]. */
    private val tls: javax.net.ssl.SSLContext? = null,
    threads: Int = 16,
    /** The address to listen on; every interface when null. */
    private val bindAddress: java.net.InetAddress? = null,
    /**
     * How many connections one address may have open, or 0 for no limit, so that one that opens many and sends or
     * reads slowly doesn't take every thread. At most a quarter of [threads]: a device often has an IPv4 and a few
     * IPv6 addresses. Streams, terminals and proxied apps use separate bounded capacity, so long views cannot
     * consume the request workers. Loopback isn't limited per address: tunnels bring everyone's requests from there.
     */
    private val perAddress: Int = 0,
    private val streamThreads: Int = threads,
    private val writeStallMs: Long = 30_000,
    private val handler: (Request) -> Response,
) {
    init {
        require(perAddress * 4 <= threads) { "one address may hold at most a quarter of the threads" }
        require(streamThreads > 0 && writeStallMs > 0)
    }

    private val pool = ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, ArrayBlockingQueue(32))
        .apply { allowCoreThreadTimeOut(true) }
    private val streams = ThreadPoolExecutor(0, streamThreads, 30, TimeUnit.SECONDS,
        java.util.concurrent.SynchronousQueue())
    private val streaming = ConnectionLimit(if (perAddress > 0) maxOf(1, streamThreads / 4) else 0)
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val leases = Executors.newSingleThreadScheduledExecutor()
    private var socket: ServerSocket? = null
    private val open = ConnectionLimit(perAddress)

    /** The port actually bound, e.g. when started on port 0. */
    val localPort get() = socket?.localPort ?: port

    fun start() {
        val server = (tls?.serverSocketFactory?.createServerSocket() ?: ServerSocket()).apply {
            reuseAddress = true
            (this as? javax.net.ssl.SSLServerSocket)?.let(ClusterTls::configureServer)
            bind(InetSocketAddress(bindAddress, port))
        }
        socket = server
        Thread({
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                val slot = open.enter(client.inetAddress)
                if (slot == null) {
                    try { client.close() } catch (_: IOException) {}
                    continue
                }
                clients.add(client)
                try {
                    pool.execute {
                        // An uncaught throwable on a pool thread takes down the whole app, so no
                        // connection may end with one (but running out of memory still does). A stack
                        // overflow is only this connection's: its stack is gone once it is caught.
                        var handedOff = false
                        try { handedOff = serve(client, slot) } catch (e: OutOfMemoryError) { throw e } catch (_: Throwable) {
                        } finally { if (!handedOff) finish(client, slot) }
                    }
                } catch (_: RejectedExecutionException) {
                    slot.leave()
                    clients.remove(client)
                    client.close()
                }
            }
        }, "http-$port").apply { isDaemon = true; start() }
    }

    fun stop() {
        socket?.close()
        pool.shutdownNow()
        streams.shutdownNow()
        leases.shutdownNow()
        clients.forEach { try { it.close() } catch (_: IOException) {} }
        clients.clear()
    }

    private fun finish(client: Socket, slot: ConnectionLimit.Slot) {
        runCatching { client.close() }
        slot.leave()
        clients.remove(client)
    }

    /** True transfers socket ownership to a stream worker; false leaves it with the caller. */
    private fun serve(client: Socket, slot: ConnectionLimit.Slot): Boolean {
        client.soTimeout = 8_000
        val peer = (client as? javax.net.ssl.SSLSocket)?.let {
            // Android's TLS socket throws java.lang.Error, not only IOException, when a handshake fails
            // (plain HTTP sent to a TLS port, a client that gives up mid-handshake).
            try { it.startHandshake() } catch (_: Exception) { return false }
            ClusterTls.clientFingerprint(it)
        }
        val input = BufferedInputStream(client.getInputStream())
        val response = try {
            val request = read(input, client.inetAddress.hostAddress.orEmpty(), peer)
                ?: return false
            client.soTimeout = 30_000
            request.bodyDeadline = { nanos ->
                val deadline = leases.schedule({ runCatching { client.close() }; Unit }, nanos, TimeUnit.NANOSECONDS)
                AutoCloseable { deadline.cancel(false); Unit }
            }
            try {
                handler(request)
            } catch (_: org.json.JSONException) {
                Response.error(400, "invalid JSON")
            } catch (_: PayloadTooLarge) {
                Response.error(413, "request body too large")
            } catch (_: IllegalArgumentException) {
                Response.error(400, "invalid request")
            } catch (_: Exception) {
                Response.error(500, "request failed")
            }
        } catch (_: Exception) {
            Response.error(400, "bad request")
        }
        if (response.raw != null || response.upgrade != null || response.stream != null) {
            val streamSlot = streaming.enter(client.inetAddress)
            if (streamSlot != null) {
                try {
                    streams.execute {
                        try { respond(client, input, response) }
                        catch (e: OutOfMemoryError) { throw e }
                        catch (_: Throwable) { }
                        finally { streamSlot.leave(); finish(client, slot) }
                    }
                    slot.leave()
                    return true
                } catch (_: RejectedExecutionException) { streamSlot.leave() }
            }
            runCatching { response.onClose?.invoke() }
            respond(client, input, Response.error(503, "Too many live streams; close one and retry"))
        } else respond(client, input, response)
        return false
    }

    private fun respond(client: Socket, input: InputStream, response: Response) {
        try {
            watchedOutput(client, response.streamAuthorized ?: response.upgradeAuthorized) { out ->
                when {
                    response.raw != null -> response.raw.invoke(client, input, out)
                    response.upgrade != null -> {
                        val head = StringBuilder("HTTP/1.1 101 Switching Protocols\r\n")
                        for ((k, v) in response.headers) head.append(k).append(": ").append(v).append("\r\n")
                        out.write(head.append("\r\n").toString().toByteArray())
                        out.flush()
                        client.soTimeout = 0
                        response.upgrade.invoke(input, out)
                    }
                    else -> write(out, response)
                }
            }
        } catch (_: Exception) {
            // The client went away or its lease expired.
        } finally { runCatching { response.onClose?.invoke() } }
    }

    /** SO_TIMEOUT does not cover writes. Watch every response, including raw proxies and static pages. */
    private fun watchedOutput(client: Socket, authorized: (() -> Boolean)?, block: (OutputStream) -> Unit) {
        val writingSince = java.util.concurrent.atomic.AtomicLong(0)
        val period = minOf(1000L, maxOf(1L, writeStallMs / 4))
        val lease = leases.scheduleWithFixedDelay({
            val since = writingSince.get()
            if (authorized != null && !runCatching(authorized).getOrDefault(false) ||
                since != 0L && System.nanoTime() - since > TimeUnit.MILLISECONDS.toNanos(writeStallMs)) {
                runCatching { client.close() }
            }
        }, period, period, TimeUnit.MILLISECONDS)
        val out = client.getOutputStream()
        val watched = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray, off: Int, len: Int) {
                writingSince.set(System.nanoTime())
                try { out.write(b, off, len) } finally { writingSince.set(0) }
            }
            override fun flush() {
                writingSince.set(System.nanoTime())
                try { out.flush() } finally { writingSince.set(0) }
            }
        }
        try { block(watched) } finally { lease.cancel(false) }
    }

    internal fun read(input: InputStream, remote: String, peer: String? = null): Request? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        val requestLine = readLine(input, deadline) ?: return null
        val parts = requestLine.split(' ')
        if (parts.size != 3 || !Regex("[A-Z]+").matches(parts[0]) || !parts[1].startsWith('/') ||
            parts[2] !in setOf("HTTP/1.1", "HTTP/1.0")) throw IOException("bad request line")
        val headers = HashMap<String, String>()
        var bytes = requestLine.length
        while (true) {
            val line = readLine(input, deadline) ?: throw IOException("truncated headers")
            bytes += line.length + 2
            if (bytes > 32768 || headers.size >= 64) throw IOException("too many headers")
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i <= 0) throw IOException("invalid header")
            val name = line.substring(0, i).lowercase()
            if (!Regex("[a-z0-9!#$%&'*+.^_`|~-]+").matches(name) || headers.containsKey(name) ||
                line.substring(i + 1).any { it.code < 32 && it != '\t' || it.code == 127 }) throw IOException("invalid header")
            headers[name] = line.substring(i + 1).trim()
        }
        if (headers["host"].isNullOrEmpty() || headers.containsKey("transfer-encoding")) throw IOException("unsupported framing")
        val length = headers["content-length"]?.let {
            if (!Regex("[0-9]+").matches(it)) throw IOException("invalid length")
            it.toLongOrNull() ?: throw IOException("invalid length")
        } ?: 0
        val target = parts[1]
        val path = decode(target.substringBefore('?'))
        val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
            decode(it.substringBefore('=')) to decode(it.substringAfter('=', ""))
        }
        return Request(parts[0], path, query, headers, input, length, remote, peer, target = target, version = parts[2])
    }

    private fun readLine(input: InputStream, deadline: Long): String? {
        val sb = StringBuilder()
        while (true) {
            if (System.nanoTime() > deadline) throw IOException("headers timed out")
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) throw IOException("line too long")
            sb.append(c.toChar())
        }
    }

    private fun write(out: OutputStream, r: Response) {
        val head = StringBuilder()
            .append("HTTP/1.1 ").append(r.status).append(' ').append(reason(r.status)).append("\r\n")
            .append("Content-Type: ").append(r.contentType).append("\r\n")
        val length = if (r.stream != null) r.length else r.body.size.toLong()
        if (r.chunked) head.append("Transfer-Encoding: chunked\r\n")
        if (length != null && !r.chunked) head.append("Content-Length: ").append(length).append("\r\n")
        head.append("Connection: close\r\n")
            .append("X-Content-Type-Options: nosniff\r\n")
        if ("Cache-Control" !in r.headers) head.append("Cache-Control: no-store\r\n")
        for ((k, v) in r.headers) head.append(k).append(": ").append(v).append("\r\n")
        head.append("\r\n")
        val buffered = BufferedOutputStream(out, 1 shl 16)
        // Preserve buffering for ordinary downloads and existing dashboard streams.
        if (r.streamAuthorized == null && !r.chunked) {
            buffered.write(head.toString().toByteArray())
            if (r.stream != null) r.stream.invoke(buffered) else buffered.write(r.body)
            buffered.flush()
            return
        }
        val sink = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (len == 0) return
                if (r.chunked) buffered.write((len.toString(16) + "\r\n").toByteArray())
                buffered.write(b, off, len)
                if (r.chunked) buffered.write(byteArrayOf(13, 10))
                buffered.flush()
            }
            override fun flush() = buffered.flush()
        }
        buffered.write(head.toString().toByteArray()); buffered.flush()
        if (r.stream != null) r.stream.invoke(sink) else sink.write(r.body)
        if (r.chunked) buffered.write("0\r\n\r\n".toByteArray())
        buffered.flush()
    }

    private fun decode(s: String) = URLDecoder.decode(s, "UTF-8")

    private fun reason(status: Int) = when (status) {
        200 -> "OK"
        201 -> "Created"
        202 -> "Accepted"
        204 -> "No Content"
        206 -> "Partial Content"
        302 -> "Found"
        304 -> "Not Modified"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        416 -> "Range Not Satisfiable"
        429 -> "Too Many Requests"
        502 -> "Bad Gateway"
        504 -> "Gateway Timeout"
        507 -> "Insufficient Storage"
        else -> if (status >= 500) "Server Error" else "Status"
    }

}

/** Largest body read into memory; bigger ones must be streamed with [Request.bodyTo]. */
private const val MAX_BODY = 1 shl 20

/** Body limit for routes that answer before the caller has authenticated (login, pairing, hooks lobby). */
const val PRE_AUTH_BODY = 16 * 1024
private const val BODY_BASE_SECONDS = 10L

/** The declared body is bigger than the route accepts; answered with 413 before reading anything. */
class PayloadTooLarge : IOException("body too large")

fun jsonArray(items: Iterable<Any>) = JSONArray().apply { items.forEach { put(it) } }
