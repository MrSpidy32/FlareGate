package com.mrspidy32.flaregate.server

import com.mrspidy32.flaregate.model.LocalOriginMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipInputStream

class EmbeddedOriginServerTest {

    private lateinit var tempDir: File
    private var activeServer: EmbeddedOriginServer? = null

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("flaregate_share_test").toFile()
    }

    @After
    fun tearDown() {
        activeServer?.stop()
        tempDir.deleteRecursively()
    }

    @Test
    fun `file share web ui lists entries escapes html blocks traversal serves ranges and zips folders`() {
        File(tempDir, "hello.txt").writeText("0123456789abcdef")
        File(tempDir, "unsafe&<tag>.txt").writeText("safe")
        val sub = File(tempDir, "docs").apply { mkdirs() }
        File(sub, "guide.md").writeText("# FlareGate Docs")

        val server = EmbeddedOriginServer(
            mode = LocalOriginMode.FILE_SHARE,
            shareProvider = LocalFileShareProvider(tempDir),
            onLog = { println(it) },
        ).also {
            activeServer = it
            it.start(0)
        }

        val homeBody = getText("${server.baseUrl}/")
        assertTrue(homeBody.contains("FlareGate File Share"))
        assertTrue(homeBody.contains("hello.txt"))
        assertTrue(homeBody.contains("unsafe&amp;&lt;tag&gt;.txt"))
        assertFalse(homeBody.contains("unsafe&<tag>.txt"))
        assertTrue(homeBody.contains("Download All (.zip)"))

        // Byte range request
        val rangeConn = (URL("${server.baseUrl}/raw?path=hello.txt").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Range", "bytes=2-5")
        }
        assertEquals(206, rangeConn.responseCode)
        assertEquals("2345", rangeConn.inputStream.bufferedReader().readText())
        rangeConn.disconnect()

        // Path traversal blocked
        val traversalConn = URL("${server.baseUrl}/raw?path=../../etc/passwd").openConnection() as HttpURLConnection
        assertEquals(400, traversalConn.responseCode)
        traversalConn.disconnect()

        // Folder ZIP streaming
        val zipBytes = URL("${server.baseUrl}/zip?dir=").openStream().use { it.readBytes() }
        val zipEntries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                zipEntries[entry.name] = zis.readBytes().toString(StandardCharsets.UTF_8)
                entry = zis.nextEntry
            }
        }
        assertEquals("0123456789abcdef", zipEntries["hello.txt"])
        assertEquals("# FlareGate Docs", zipEntries["docs/guide.md"])
    }

    @Test
    fun `http proxy supports gateway forwarding auth connect and websocket tunnel`() {
        // Local echo/HTTP target on separate loopback port
        val echoHttp = ServerSocket(0)
        val echoPort = echoHttp.localPort
        val echoThread = Thread({
            while (!echoHttp.isClosed) {
                try {
                    val s = echoHttp.accept()
                    Thread {
                        s.use { sock ->
                            val input = sock.getInputStream()
                            val firstLine = ByteArrayOutputStream()
                            while (true) {
                                val b = input.read()
                                if (b == -1 || b == '\n'.code) break
                                firstLine.write(b)
                            }
                            val line = firstLine.toString("ASCII").trim()
                            val out = sock.getOutputStream()
                            if (line.startsWith("PING:")) {
                                out.write("PONG:${line.substringAfter("PING:")}\n".toByteArray(StandardCharsets.US_ASCII))
                                out.flush()
                            } else {
                                // Drain headers
                                while (true) {
                                    val buf = ByteArray(1024)
                                    if (input.available() <= 0) break
                                    input.read(buf)
                                }
                                val body = "TARGET_OK:$line".toByteArray(StandardCharsets.UTF_8)
                                val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                    .toByteArray(StandardCharsets.US_ASCII)
                                out.write(resp)
                                out.write(body)
                                out.flush()
                            }
                        }
                    }.start()
                } catch (_: Exception) {
                    break
                }
            }
        }, "test-echo").apply {
            isDaemon = true
            start()
        }

        try {
            val proxy = EmbeddedOriginServer(
                mode = LocalOriginMode.HTTP_PROXY,
                proxyAuthEnabled = true,
                proxyUsername = "alice",
                proxyPassword = "secret-key",
            ).also {
                activeServer = it
                it.start(0)
            }

            // Unauthorized rejected
            val unauthConn = URL("${proxy.baseUrl}/").openConnection() as HttpURLConnection
            assertEquals(401, unauthConn.responseCode)
            unauthConn.disconnect()

            // Path gateway forwarding with ?key=...
            val proxied = getText("${proxy.baseUrl}/proxy?url=${ShareWebUiRenderer.urlEncode("http://127.0.0.1:$echoPort/hi")}&key=secret-key")
            assertTrue(proxied.contains("TARGET_OK:GET /hi"))

            // Direct CONNECT tunnel with Basic auth
            Socket("127.0.0.1", proxy.port).use { sock ->
                val basic = Base64.getEncoder().encodeToString("alice:secret-key".toByteArray())
                val out = sock.getOutputStream()
                out.write(
                    ("CONNECT 127.0.0.1:$echoPort HTTP/1.1\r\nHost: 127.0.0.1:$echoPort\r\nProxy-Authorization: Basic $basic\r\n\r\n")
                        .toByteArray(StandardCharsets.US_ASCII),
                )
                out.flush()
                val inp = sock.getInputStream()
                val hdrBuf = ByteArray(256)
                val hdrLen = inp.read(hdrBuf)
                val hdrStr = String(hdrBuf, 0, hdrLen, StandardCharsets.US_ASCII)
                assertTrue(hdrStr.contains("200 Connection Established"))
                out.write("PING:CONNECT\n".toByteArray(StandardCharsets.US_ASCII))
                out.flush()
                val reply = ByteArray(64)
                val replyLen = inp.read(reply)
                assertTrue(String(reply, 0, replyLen, StandardCharsets.US_ASCII).contains("PONG:CONNECT"))
            }

            // WebSocket tunnel /_ws_tunnel
            Socket("127.0.0.1", proxy.port).use { sock ->
                val out = sock.getOutputStream()
                val wsKey = Base64.getEncoder().encodeToString("0123456789abcdef".toByteArray())
                out.write(
                    (
                        "GET /_ws_tunnel?target=127.0.0.1:$echoPort&key=secret-key HTTP/1.1\r\n" +
                            "Host: 127.0.0.1:${proxy.port}\r\n" +
                            "Upgrade: websocket\r\n" +
                            "Connection: Upgrade\r\n" +
                            "Sec-WebSocket-Key: $wsKey\r\n" +
                            "Sec-WebSocket-Version: 13\r\n\r\n"
                        ).toByteArray(StandardCharsets.US_ASCII),
                )
                out.flush()
                val inp = sock.getInputStream()
                val hsBuf = ByteArray(512)
                val hsLen = inp.read(hsBuf)
                val hsText = String(hsBuf, 0, hsLen, StandardCharsets.US_ASCII)
                assertTrue(hsText.contains("101 Switching Protocols"))
                assertTrue(hsText.contains(EmbeddedOriginServer.computeWebSocketAccept(wsKey)))

                // Send masked client binary frame: "PING:WS\n"
                val msg = "PING:WS\n".toByteArray(StandardCharsets.US_ASCII)
                val mask = byteArrayOf(1, 2, 3, 4)
                out.write(byteArrayOf(0x82.toByte(), (0x80 or msg.size).toByte()))
                out.write(mask)
                for (i in msg.indices) out.write(msg[i].toInt() xor mask[i and 3].toInt())
                out.flush()

                // Read unmasked server binary frame: "PONG:WS\n"
                val b0 = inp.read()
                val b1 = inp.read()
                assertEquals(0x82, b0)
                val len = b1 and 0x7F
                val payload = ByteArray(len)
                var off = 0
                while (off < len) off += inp.read(payload, off, len - off)
                assertEquals("PONG:WS\n", String(payload, StandardCharsets.US_ASCII))
            }

            assertTrue(proxy.requestsServed.get() >= 4L)
        } finally {
            echoHttp.close()
            echoThread.interrupt()
        }
    }

    private fun getText(url: String): String =
        (URL(url).openConnection() as HttpURLConnection).run {
            try {
                inputStream.bufferedReader().readText()
            } finally {
                disconnect()
            }
        }
}
