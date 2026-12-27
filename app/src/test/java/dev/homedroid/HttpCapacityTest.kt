package dev.homedroid

import org.junit.Assert.*
import org.junit.Test
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class HttpCapacityTest {
    private fun connect(port: Int, path: String) = Socket().apply {
        receiveBufferSize = 1024
        connect(java.net.InetSocketAddress("127.0.0.1", port))
        soTimeout = 5000
        getOutputStream().write("GET $path HTTP/1.1\r\nHost: phone\r\n\r\n".toByteArray())
    }

    @Test(timeout = 10_000) fun occupiedStreamCapacityDoesNotStarveOrdinaryRequests() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val http = Http(0, threads = 1, streamThreads = 1) { r ->
            if (r.path == "/stream") Response(200, byteArrayOf(), stream = { entered.countDown(); release.await() })
            else Response.ok()
        }
        http.start()
        try {
            connect(http.localPort, "/stream").use {
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                connect(http.localPort, "/stream").use { rejected ->
                    assertTrue(rejected.getInputStream().bufferedReader().readLine().contains("503"))
                }
                connect(http.localPort, "/status").use { status ->
                    assertTrue(status.getInputStream().bufferedReader().readLine().contains("200"))
                }
            }
        } finally { release.countDown(); http.stop() }
    }

    @Test(timeout = 10_000) fun stalledOrdinaryWritesReleaseTheirWorker() {
        val entered = CountDownLatch(1)
        val http = Http(0, threads = 1, writeStallMs = 150) { r ->
            if (r.path == "/large") { entered.countDown(); Response(200, ByteArray(8 shl 20)) }
            else Response.ok()
        }
        http.start()
        try {
            connect(http.localPort, "/large").use {
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                connect(http.localPort, "/status").use { status ->
                    assertTrue(status.getInputStream().bufferedReader().readLine().contains("200"))
                }
            }
        } finally { http.stop() }
    }
    @Test(timeout = 10_000) fun stalledDownloadsReleaseStreamSlotsAndRunOnClose() {
        val closed = CountDownLatch(1)
        val http = Http(0, threads = 1, streamThreads = 1, writeStallMs = 150) {
            Response(200, byteArrayOf(), stream = { out ->
                val bytes = ByteArray(64 * 1024)
                while (true) out.write(bytes)
            }, onClose = { closed.countDown() })
        }
        http.start()
        try {
            connect(http.localPort, "/download").use {
                assertTrue("the watchdog must close blocked writes and release the stream slot", closed.await(5, TimeUnit.SECONDS))
            }
        } finally { http.stop() }
    }

    @Test(timeout = 20_000) fun uploadDeadlineClosesEvenACompletelyBlockedRead() {
        val http = Http(0, threads = 1) { r ->
            if (r.method == "POST") r.bodyTo(java.io.ByteArrayOutputStream())
            Response.ok()
        }
        http.start()
        try {
            Socket("127.0.0.1", http.localPort).use { client ->
                client.soTimeout = 15_000
                client.getOutputStream().write("POST /upload HTTP/1.1\r\nHost: phone\r\nContent-Length: 1000\r\n\r\nx".toByteArray())
                assertEquals(-1, client.getInputStream().read())
            }
            connect(http.localPort, "/status").use { status ->
                assertTrue(status.getInputStream().bufferedReader().readLine().contains("200"))
            }
        } finally { http.stop() }
    }

}
