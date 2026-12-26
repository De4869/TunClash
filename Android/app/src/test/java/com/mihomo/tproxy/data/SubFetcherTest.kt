package com.mihomo.tproxy.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger

class SubFetcherTest {

    private fun withServer(
        responder: (String) -> Pair<String, ByteArray>,
        block: (String) -> Unit
    ) {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val worker = Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    sock.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        val reqLine = reader.readLine() ?: return@use
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                        }
                        val path = reqLine.split(" ").getOrElse(1) { "/" }
                        val (head, body) = responder(path)
                        val out = s.getOutputStream()
                        out.write(head.toByteArray(Charsets.US_ASCII))
                        if (body.isNotEmpty()) out.write(body)
                        out.flush()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            block("http://127.0.0.1:${server.localPort}")
        } finally {
            runCatching { server.close() }
            worker.join(1000)
        }
    }

    @Test
    fun fetchReadsBodyAndUserInfoFromHttpEndpoint() {
        val body = "proxies: []\n".toByteArray(Charsets.UTF_8)
        withServer({ path ->
            val head = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: text/yaml\r\n")
                append("Content-Length: ${body.size}\r\n")
                append("subscription-userinfo: upload=11; download=22; total=33; expire=44\r\n")
                append("Content-Disposition: attachment; filename=\"demo.yaml\"\r\n")
                append("Connection: close\r\n\r\n")
            }
            if (path == "/sub") head to body else "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" to ByteArray(0)
        }) { base ->
            val result = SubFetcher.fetch("$base/sub", timeoutMs = 4000)
            assertEquals("proxies: []\n", result.content)
            assertEquals(11L, result.upload)
            assertEquals(22L, result.download)
            assertEquals(33L, result.total)
            assertEquals(44L, result.expire)
            assertEquals("demo.yaml", result.title)
        }
    }

    @Test
    fun fetchRejectsOversizedBodyEvenWithoutContentLength() {
        val body = ByteArray(4096) { 'a'.code.toByte() }
        withServer({
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n" to body
        }) { base ->
            val result = runCatching { SubFetcher.fetch("$base/big", timeoutMs = 4000, maxBytes = 1024) }
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("大小限制"))
        }
    }

    @Test
    fun fetchRejectsNonHttpRedirectTargets() {
        val calls = AtomicInteger(0)
        withServer({ path ->
            if (path == "/redir") {
                "HTTP/1.1 302 Found\r\nLocation: file:///data/local/tmp/x\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" to ByteArray(0)
            } else {
                calls.incrementAndGet()
                "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n" to "ok".toByteArray()
            }
        }) { base ->
            val result = runCatching { SubFetcher.fetch("$base/redir", timeoutMs = 4000) }
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("重定向协议"))
            assertEquals(0, calls.get())
        }
    }
}
