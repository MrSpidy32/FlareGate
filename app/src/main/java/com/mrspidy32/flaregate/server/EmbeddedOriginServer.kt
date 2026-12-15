package com.mrspidy32.flaregate.server

import com.mrspidy32.flaregate.model.LocalOriginMode
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Lightweight loopback HTTP/1.1 server backing built-in File/Folder Sharing and HTTP Proxy modes.
 */
class EmbeddedOriginServer(
    private val mode: LocalOriginMode,
    private val shareProvider: ShareContentProvider? = null,
    private val proxyAuthEnabled: Boolean = false,
    private val proxyUsername: String = "",
    private val proxyPassword: String = "",
    private val onLog: (String) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    val requestsServed = AtomicLong(0L)
    val bytesIn = AtomicLong(0L)
    val bytesOut = AtomicLong(0L)

    var port: Int = 0
        private set

    val baseUrl: String
        get() = "http://127.0.0.1:$port"

    fun start(bindPort: Int = 0): Int {
        check(running.compareAndSet(false, true)) { "Server already started" }
        val socket = ServerSocket(bindPort, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        port = socket.localPort

        acceptThread = Thread({
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    executor.execute { handleClient(client) }
                } catch (_: IOException) {
                    if (running.get()) {
                        onLog("Local origin server accept loop stopped")
                    }
                    break
                }
            }
        }, "flaregate-origin-$port").apply {
            isDaemon = true
            start()
        }
        return port
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        executor.shutdownNow()
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream(), 8192)
            val output = socket.getOutputStream()
            try {
                val headerBytes = readHeaderBlock(input) ?: return
                bytesIn.addAndGet(headerBytes.size.toLong())
                val parsed = parseHttpRequest(headerBytes) ?: run {
                    writeSimpleResponse(output, 400, "Bad Request", "Invalid HTTP request")
                    return
                }

                requestsServed.incrementAndGet()

                when (mode) {
                    LocalOriginMode.FILE_SHARE -> handleFileShare(parsed, output)
                    LocalOriginMode.HTTP_PROXY -> handleHttpProxy(parsed, input, output, socket)
                    else -> writeSimpleResponse(output, 503, "Service Unavailable", "Origin mode not active")
                }
            } catch (e: Exception) {
                onLog("Local origin request failed: ${e.message ?: e.javaClass.simpleName}")
                runCatching { writeSimpleResponse(output, 500, "Internal Server Error", "Local origin request failed") }
            }
        }
    }

    private fun handleFileShare(req: HttpRequestHead, rawOut: OutputStream) {
        val provider = shareProvider ?: run {
            writeSimpleResponse(rawOut, 503, "Service Unavailable", "No shared file or folder configured")
            return
        }
        if (req.method != "GET" && req.method != "HEAD") {
            writeSimpleResponse(rawOut, 405, "Method Not Allowed", "Read-only share server")
            return
        }

        val uriPath = req.target.substringBefore('?')
        val query = parseQueryParams(req.target.substringAfter('?', ""))
        val headOnly = req.method == "HEAD"

        when (uriPath) {
            "/", "/browse" -> {
                if (!provider.isDirectory) {
                    val entry = provider.resolveEntry("") ?: run {
                        writeSimpleResponse(rawOut, 404, "Not Found", "Shared file is unavailable")
                        return
                    }
                    val html = ShareWebUiRenderer.renderSingleFilePage(entry)
                    writeHtmlResponse(rawOut, html, headOnly)
                } else {
                    val dir = query["dir"].orEmpty()
                    val cleanDir = sanitizeRelativePath(dir) ?: run {
                        writeSimpleResponse(rawOut, 400, "Bad Request", "Invalid directory path")
                        return
                    }
                    val entries = provider.listChildren(cleanDir)
                    val html = ShareWebUiRenderer.renderDirectoryPage(provider.rootName, cleanDir, entries)
                    writeHtmlResponse(rawOut, html, headOnly)
                }
            }

            "/raw", "/file" -> {
                val relPath = query["path"].orEmpty()
                val download = query["download"] == "1" || query["download"] == "true"
                serveFileStream(provider, relPath, req.headers["range"], download, headOnly, rawOut)
            }

            "/zip" -> {
                if (!provider.isDirectory) {
                    writeSimpleResponse(rawOut, 400, "Bad Request", "ZIP archive requires folder share mode")
                    return
                }
                val dir = sanitizeRelativePath(query["dir"].orEmpty()) ?: run {
                    writeSimpleResponse(rawOut, 400, "Bad Request", "Invalid directory path")
                    return
                }
                serveDirectoryZip(provider, dir, headOnly, rawOut)
            }

            else -> writeSimpleResponse(rawOut, 404, "Not Found", "Unknown route")
        }
    }

    private fun serveFileStream(
        provider: ShareContentProvider,
        rawRelPath: String,
        rangeHeader: String?,
        download: Boolean,
        headOnly: Boolean,
        rawOut: OutputStream,
    ) {
        val clean = sanitizeRelativePath(rawRelPath) ?: run {
            writeSimpleResponse(rawOut, 400, "Bad Request", "Invalid file path")
            return
        }
        val entry = provider.resolveEntry(clean) ?: run {
            writeSimpleResponse(rawOut, 404, "Not Found", "File not found")
            return
        }
        if (entry.isDirectory) {
            writeSimpleResponse(rawOut, 400, "Bad Request", "Path points to a directory")
            return
        }

        val totalSize = entry.sizeBytes
        val dispositionType = if (download) "attachment" else "inline"
        val safeName = entry.name.replace("\"", "_")
        val baseHeaders = StringBuilder()
            .append("Content-Type: ").append(entry.mimeType).append("\r\n")
            .append("Accept-Ranges: bytes\r\n")
            .append("Content-Disposition: ").append(dispositionType).append("; filename=\"").append(safeName).append("\"\r\n")
            .append("Connection: close\r\n")

        val byteRange = if (totalSize > 0L && rangeHeader != null) parseByteRange(rangeHeader, totalSize) else null
        if (rangeHeader != null && totalSize > 0L && byteRange == null) {
            val headers = "Content-Range: bytes */$totalSize\r\nConnection: close\r\nContent-Length: 0\r\n"
            writeHeaders(rawOut, 416, "Range Not Satisfiable", headers)
            return
        }

        if (byteRange != null) {
            val (start, end) = byteRange
            val len = end - start + 1L
            baseHeaders
                .append("Content-Range: bytes ").append(start).append("-").append(end).append("/").append(totalSize).append("\r\n")
                .append("Content-Length: ").append(len).append("\r\n")
            writeHeaders(rawOut, 206, "Partial Content", baseHeaders.toString())
            if (!headOnly) {
                provider.openInputStream(entry.relativePath)?.use { stream ->
                    skipFully(stream, start)
                    copyExact(stream, rawOut, len)
                }
            }
            return
        }

        if (totalSize >= 0L) {
            baseHeaders.append("Content-Length: ").append(totalSize).append("\r\n")
            writeHeaders(rawOut, 200, "OK", baseHeaders.toString())
            if (!headOnly) {
                provider.openInputStream(entry.relativePath)?.use { stream ->
                    copyStream(stream, rawOut)
                }
            }
        } else {
            baseHeaders.append("Transfer-Encoding: chunked\r\n")
            writeHeaders(rawOut, 200, "OK", baseHeaders.toString())
            if (!headOnly) {
                ChunkedOutputStream(rawOut).also { chunked ->
                    provider.openInputStream(entry.relativePath)?.use { stream ->
                        copyStream(stream, chunked)
                    }
                    chunked.finish()
                }
            }
        }
    }

    private fun serveDirectoryZip(
        provider: ShareContentProvider,
        cleanDir: String,
        headOnly: Boolean,
        rawOut: OutputStream,
    ) {
        val baseLabel = cleanDir.substringAfterLast('/').ifBlank { provider.rootName }.replace("\"", "_")
        val headers = buildString {
            append("Content-Type: application/zip\r\n")
            append("Content-Disposition: attachment; filename=\"").append(baseLabel).append(".zip\"\r\n")
            append("Transfer-Encoding: chunked\r\n")
            append("Connection: close\r\n")
        }
        writeHeaders(rawOut, 200, "OK", headers)
        if (headOnly) return

        val chunked = ChunkedOutputStream(rawOut)
        ZipOutputStream(CountingOutputStream(chunked, bytesOut)).use { zipOut ->
            writeDirectoryToZip(provider, cleanDir, "", 0, zipOut)
        }
        chunked.finish()
    }

    private fun writeDirectoryToZip(
        provider: ShareContentProvider,
        dirPath: String,
        zipPrefix: String,
        depth: Int,
        zipOut: ZipOutputStream,
    ) {
        if (depth >= MAX_ZIP_DEPTH) return
        for (entry in provider.listChildren(dirPath)) {
            val entryZipPath = if (zipPrefix.isEmpty()) entry.name else "$zipPrefix/${entry.name}"
            if (entry.isDirectory) {
                writeDirectoryToZip(provider, entry.relativePath, entryZipPath, depth + 1, zipOut)
            } else {
                provider.openInputStream(entry.relativePath)?.use { stream ->
                    zipOut.putNextEntry(ZipEntry(entryZipPath))
                    val buf = ByteArray(16_384)
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        zipOut.write(buf, 0, read)
                    }
                    zipOut.closeEntry()
                }
            }
        }
    }

    private fun handleHttpProxy(
        req: HttpRequestHead,
        input: BufferedInputStream,
        output: OutputStream,
        clientSocket: Socket,
    ) {
        val query = parseQueryParams(req.target.substringAfter('?', ""))
        if (!isAuthorizedForProxy(req, query)) {
            val isDirectProxy = req.method == "CONNECT" || req.target.startsWith("http://", true) || req.target.startsWith("https://", true)
            if (isDirectProxy) {
                val h = "Proxy-Authenticate: Basic realm=\"FlareGate Proxy\"\r\nConnection: close\r\nContent-Length: 0\r\n"
                writeHeaders(output, 407, "Proxy Authentication Required", h)
            } else {
                val h = "WWW-Authenticate: Basic realm=\"FlareGate Proxy\"\r\nConnection: close\r\n"
                writeSimpleResponse(output, 401, "Unauthorized", "Proxy authentication required", h)
            }
            return
        }

        if (req.method.equals("CONNECT", ignoreCase = true)) {
            handleConnectProxy(req.target, input, output, clientSocket)
            return
        }

        val uriPath = req.target.substringBefore('?')
        val isWsUpgrade = req.headers["upgrade"]?.equals("websocket", ignoreCase = true) == true
        if (uriPath == "/_ws_tunnel" && isWsUpgrade) {
            handleWebSocketTunnel(req, query, input, output, clientSocket)
            return
        }

        if (uriPath == "/bridge.py") {
            val script = buildPythonBridgeScript(req.headers["host"], query["key"].orEmpty())
            val bodyBytes = script.toByteArray(StandardCharsets.UTF_8)
            val headers = buildString {
                append("Content-Type: text/x-python; charset=utf-8\r\n")
                append("Content-Disposition: attachment; filename=\"flaregate_bridge.py\"\r\n")
                append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                append("Connection: close\r\n")
            }
            writeHeaders(output, 200, "OK", headers)
            output.write(bodyBytes)
            output.flush()
            bytesOut.addAndGet(bodyBytes.size.toLong())
            return
        }

        val targetUrl = resolveForwardProxyUrl(req, query)
        if (targetUrl == null) {
            if (uriPath == "/") {
                val html = ShareWebUiRenderer.renderProxyDashboardPage(
                    authRequired = proxyAuthEnabled,
                    keyParamHint = query["key"].orEmpty(),
                )
                writeHtmlResponse(output, html, req.method == "HEAD")
            } else {
                writeSimpleResponse(output, 400, "Bad Request", "Missing proxy target URL (?url=https://... or X-Proxy-Target)")
            }
            return
        }

        forwardHttpRequest(req, targetUrl, query, uriPath == "/proxy", input, output)
    }

    private fun handleConnectProxy(
        authority: String,
        clientIn: InputStream,
        clientOut: OutputStream,
        clientSocket: Socket,
    ) {
        val (host, targetPort) = parseHostPort(authority, 443) ?: run {
            writeSimpleResponse(clientOut, 400, "Bad Request", "Invalid CONNECT host:port")
            return
        }
        if (isSelfTarget(host, targetPort)) {
            writeSimpleResponse(clientOut, 403, "Forbidden", "Loopback target blocked")
            return
        }
        val upstream = try {
            Socket().apply {
                connect(InetSocketAddress(host, targetPort), 10_000)
                soTimeout = 60_000
            }
        } catch (e: IOException) {
            writeSimpleResponse(clientOut, 502, "Bad Gateway", "Failed to connect to $host:$targetPort: ${e.message}")
            return
        }

        upstream.use { remote ->
            clientSocket.soTimeout = 60_000
            val ack = "HTTP/1.1 200 Connection Established\r\nConnection: close\r\n\r\n"
                .toByteArray(StandardCharsets.US_ASCII)
            clientOut.write(ack)
            clientOut.flush()
            bytesOut.addAndGet(ack.size.toLong())

            relayBidirectional(clientIn, clientOut, remote.getInputStream(), remote.getOutputStream())
        }
    }

    private fun handleWebSocketTunnel(
        req: HttpRequestHead,
        query: Map<String, String>,
        clientIn: InputStream,
        clientOut: OutputStream,
        clientSocket: Socket,
    ) {
        val wsKey = req.headers["sec-websocket-key"] ?: run {
            writeSimpleResponse(clientOut, 400, "Bad Request", "Missing Sec-WebSocket-Key")
            return
        }
        val rawTarget = query["target"] ?: query["host"]?.let { h ->
            val p = query["port"]?.toIntOrNull() ?: 443
            "$h:$p"
        }.orEmpty()
        val (host, targetPort) = parseHostPort(rawTarget, 443) ?: run {
            writeSimpleResponse(clientOut, 400, "Bad Request", "Invalid target host:port")
            return
        }
        if (isSelfTarget(host, targetPort)) {
            writeSimpleResponse(clientOut, 403, "Forbidden", "Loopback target blocked")
            return
        }

        val upstream = try {
            Socket().apply {
                connect(InetSocketAddress(host, targetPort), 10_000)
                soTimeout = 60_000
            }
        } catch (e: IOException) {
            writeSimpleResponse(clientOut, 502, "Bad Gateway", "Upstream connect error: ${e.message}")
            return
        }

        upstream.use { remote ->
            clientSocket.soTimeout = 120_000
            val accept = computeWebSocketAccept(wsKey)
            val handshake = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: ").append(accept).append("\r\n\r\n")
            }.toByteArray(StandardCharsets.US_ASCII)
            clientOut.write(handshake)
            clientOut.flush()
            bytesOut.addAndGet(handshake.size.toLong())

            relayWebSocketTcp(clientIn, clientOut, remote.getInputStream(), remote.getOutputStream())
        }
    }

    private fun relayWebSocketTcp(
        wsIn: InputStream,
        wsOut: OutputStream,
        tcpIn: InputStream,
        tcpOut: OutputStream,
    ) {
        val wsOutLock = Any()
        val closed = AtomicBoolean(false)

        val tcpToWs = Thread({
            val buf = ByteArray(16_384)
            try {
                while (!closed.get()) {
                    val read = tcpIn.read(buf)
                    if (read < 0) break
                    bytesIn.addAndGet(read.toLong())
                    synchronized(wsOutLock) {
                        writeWebSocketFrame(wsOut, 0x2, buf, read)
                        bytesOut.addAndGet(read.toLong())
                    }
                }
            } catch (_: IOException) {
                // Stream closed.
            } finally {
                closed.set(true)
                synchronized(wsOutLock) {
                    runCatching { writeWebSocketFrame(wsOut, 0x8, ByteArray(0), 0) }
                }
            }
        }, "fg-ws-tx").apply {
            isDaemon = true
            start()
        }

        try {
            while (!closed.get()) {
                val frame = readWebSocketFrame(wsIn) ?: break
                when (frame.opcode) {
                    0x0, 0x1, 0x2 -> {
                        if (frame.payload.isNotEmpty()) {
                            bytesIn.addAndGet(frame.payload.size.toLong())
                            tcpOut.write(frame.payload)
                            tcpOut.flush()
                            bytesOut.addAndGet(frame.payload.size.toLong())
                        }
                    }

                    0x8 -> break
                    0x9 -> synchronized(wsOutLock) {
                        writeWebSocketFrame(wsOut, 0xA, frame.payload, frame.payload.size)
                    }
                }
            }
        } catch (_: IOException) {
            // Client closed.
        } finally {
            closed.set(true)
            runCatching { tcpOut.close() }
            runCatching { tcpIn.close() }
            runCatching { tcpToWs.join(1_500) }
        }
    }

    private fun forwardHttpRequest(
        req: HttpRequestHead,
        targetUrl: String,
        query: Map<String, String>,
        rewriteRedirectsForUi: Boolean,
        clientIn: InputStream,
        clientOut: OutputStream,
    ) {
        val parsed = runCatching { URL(targetUrl) }.getOrNull() ?: run {
            writeSimpleResponse(clientOut, 400, "Bad Request", "Malformed target URL")
            return
        }
        val scheme = parsed.protocol.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            writeSimpleResponse(clientOut, 400, "Bad Request", "Only http and https URLs are supported")
            return
        }
        val targetPort = if (parsed.port > 0) parsed.port else parsed.defaultPort
        if (isSelfTarget(parsed.host, targetPort)) {
            writeSimpleResponse(clientOut, 403, "Forbidden", "Loopback target blocked")
            return
        }

        val contentLength = req.headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val bodyBytes = if (contentLength > 0L && contentLength <= MAX_FORWARD_BODY_BYTES) {
            readExactBytes(clientIn, contentLength.toInt())
        } else {
            null
        }
        if (contentLength > MAX_FORWARD_BODY_BYTES) {
            writeSimpleResponse(clientOut, 413, "Payload Too Large", "Request body exceeds 16 MB limit")
            return
        }

        val conn = (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = req.method
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            useCaches = false
            doInput = true
            doOutput = bodyBytes != null
            for ((k, v) in req.rawHeaders) {
                val lower = k.lowercase(Locale.US)
                if (lower !in HOP_BY_HOP_HEADERS &&
                    lower != "host" &&
                    lower != "x-proxy-target" &&
                    lower != "proxy-authorization" &&
                    lower != "accept-encoding"
                ) {
                    setRequestProperty(k, v)
                }
            }
        }

        try {
            if (bodyBytes != null) {
                conn.outputStream.use { os ->
                    os.write(bodyBytes)
                    bytesOut.addAndGet(bodyBytes.size.toLong())
                }
            }
            val code = conn.responseCode
            val message = conn.responseMessage ?: "OK"
            val headerBlock = StringBuilder()
            for ((k, values) in conn.headerFields) {
                if (k == null) continue
                val lower = k.lowercase(Locale.US)
                if (lower in HOP_BY_HOP_HEADERS || lower == "content-length" || lower == "transfer-encoding") {
                    continue
                }
                for (v in values) {
                    val outVal = if (rewriteRedirectsForUi && lower == "location") {
                        val resolvedLocation = runCatching { parsed.toURI().resolve(v).toString() }.getOrNull() ?: v
                        val keyArg = query["key"]?.takeIf { it.isNotBlank() }?.let { "&key=${ShareWebUiRenderer.urlEncode(it)}" }.orEmpty()
                        "/proxy?url=${ShareWebUiRenderer.urlEncode(resolvedLocation)}$keyArg"
                    } else {
                        v
                    }
                    headerBlock.append(k).append(": ").append(outVal).append("\r\n")
                }
            }

            val respStream = (if (code >= 400) conn.errorStream else null) ?: runCatching { conn.inputStream }.getOrNull()
            if (req.method == "HEAD" || code == 204 || code == 304 || respStream == null) {
                headerBlock.append("Content-Length: 0\r\nConnection: close\r\n")
                writeHeaders(clientOut, code, message, headerBlock.toString())
            } else {
                headerBlock.append("Transfer-Encoding: chunked\r\nConnection: close\r\n")
                writeHeaders(clientOut, code, message, headerBlock.toString())
                val chunked = ChunkedOutputStream(clientOut)
                respStream.use { stream ->
                    val buf = ByteArray(16_384)
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        bytesIn.addAndGet(read.toLong())
                        chunked.write(buf, 0, read)
                        bytesOut.addAndGet(read.toLong())
                    }
                }
                chunked.finish()
            }
        } catch (e: IOException) {
            writeSimpleResponse(clientOut, 502, "Bad Gateway", "Upstream request failed: ${e.message}")
        } finally {
            conn.disconnect()
        }
    }

    private fun isAuthorizedForProxy(req: HttpRequestHead, query: Map<String, String>): Boolean {
        if (!proxyAuthEnabled || proxyPassword.isBlank()) return true
        val expectedKey = proxyPassword
        if (req.headers["x-proxy-key"] == expectedKey || query["key"] == expectedKey) {
            return true
        }
        val authHeader = req.headers["proxy-authorization"] ?: req.headers["authorization"] ?: return false
        if (!authHeader.startsWith("Basic ", ignoreCase = true)) return false
        val encoded = authHeader.substring(6).trim()
        val decoded = runCatching {
            String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8)
        }.getOrNull() ?: return false
        val colon = decoded.indexOf(':')
        if (colon < 0) return false
        val u = decoded.substring(0, colon)
        val p = decoded.substring(colon + 1)
        val expectedUser = proxyUsername.ifBlank { "flaregate" }
        return u == expectedUser && p == expectedKey
    }

    private fun resolveForwardProxyUrl(req: HttpRequestHead, query: Map<String, String>): String? {
        if (req.target.startsWith("http://", true) || req.target.startsWith("https://", true)) {
            return req.target
        }
        req.headers["x-proxy-target"]?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        val uriPath = req.target.substringBefore('?')
        if (uriPath == "/proxy") {
            return query["url"]?.takeIf { it.isNotBlank() }
        }
        val trimmedPath = uriPath.removePrefix("/")
        if (trimmedPath.startsWith("http://", true) || trimmedPath.startsWith("https://", true)) {
            val rawQuery = req.target.substringAfter('?', "")
            return if (rawQuery.isEmpty()) trimmedPath else "$trimmedPath?$rawQuery"
        }
        return null
    }

    private fun isSelfTarget(host: String, targetPort: Int): Boolean {
        if (targetPort != port) return false
        val lower = host.lowercase(Locale.US)
        return lower == "127.0.0.1" || lower == "localhost" || lower == "::1" || lower == "[::1]"
    }

    private fun writeHtmlResponse(out: OutputStream, html: String, headOnly: Boolean) {
        val body = html.toByteArray(StandardCharsets.UTF_8)
        val headers = "Content-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n"
        writeHeaders(out, 200, "OK", headers)
        if (!headOnly) {
            out.write(body)
            out.flush()
            bytesOut.addAndGet(body.size.toLong())
        }
    }

    private fun writeSimpleResponse(
        out: OutputStream,
        code: Int,
        reason: String,
        message: String,
        extraHeaders: String = "Connection: close\r\n",
    ) {
        val body = message.toByteArray(StandardCharsets.UTF_8)
        val headers = "Content-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\n$extraHeaders"
        writeHeaders(out, code, reason, headers)
        out.write(body)
        out.flush()
        bytesOut.addAndGet(body.size.toLong())
    }

    private fun writeHeaders(out: OutputStream, code: Int, reason: String, headers: String) {
        val bytes = "HTTP/1.1 $code $reason\r\n$headers\r\n".toByteArray(StandardCharsets.US_ASCII)
        out.write(bytes)
        out.flush()
        bytesOut.addAndGet(bytes.size.toLong())
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(32_768)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            output.write(buf, 0, read)
            bytesOut.addAndGet(read.toLong())
        }
        output.flush()
    }

    private fun copyExact(input: InputStream, output: OutputStream, length: Long) {
        val buf = ByteArray(32_768)
        var remaining = length
        while (remaining > 0L) {
            val maxRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = input.read(buf, 0, maxRead)
            if (read <= 0) break
            output.write(buf, 0, read)
            bytesOut.addAndGet(read.toLong())
            remaining -= read.toLong()
        }
        output.flush()
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = input.read(discard, 0, minOf(discard.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read.toLong()
            }
        }
    }

    private fun relayBidirectional(
        aIn: InputStream,
        aOut: OutputStream,
        bIn: InputStream,
        bOut: OutputStream,
    ) {
        val done = AtomicBoolean(false)
        val t1 = Thread({
            val buf = ByteArray(16_384)
            try {
                while (!done.get()) {
                    val n = aIn.read(buf)
                    if (n < 0) break
                    bytesIn.addAndGet(n.toLong())
                    bOut.write(buf, 0, n)
                    bOut.flush()
                    bytesOut.addAndGet(n.toLong())
                }
            } catch (_: IOException) {
                // Closed.
            } finally {
                done.set(true)
                runCatching { bOut.close() }
            }
        }, "fg-relay-up").apply {
            isDaemon = true
            start()
        }

        val buf = ByteArray(16_384)
        try {
            while (!done.get()) {
                val n = bIn.read(buf)
                if (n < 0) break
                bytesIn.addAndGet(n.toLong())
                aOut.write(buf, 0, n)
                aOut.flush()
                bytesOut.addAndGet(n.toLong())
            }
        } catch (_: IOException) {
            // Closed.
        } finally {
            done.set(true)
            runCatching { aOut.close() }
            runCatching { t1.join(1_500) }
        }
    }

    private fun readHeaderBlock(input: InputStream): ByteArray? {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (baos.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toByteArray()
            baos.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return baos.toByteArray()
                b == '\r'.code -> 1
                else -> 0
            }
        }
        return null
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(out, offset, count - offset)
            if (read <= 0) break
            bytesIn.addAndGet(read.toLong())
            offset += read
        }
        return if (offset == count) out else out.copyOf(offset)
    }

    private fun parseHttpRequest(headerBytes: ByteArray): HttpRequestHead? {
        val rawText = String(headerBytes, StandardCharsets.US_ASCII)
        val lines = rawText.split("\r\n")
        val requestLine = lines.firstOrNull { it.isNotBlank() } ?: return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.US)
        val target = parts[1]

        val rawHeaders = mutableListOf<Pair<String, String>>()
        val headerMap = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isBlank()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            rawHeaders += name to value
            headerMap[name.lowercase(Locale.US)] = value
        }
        return HttpRequestHead(method, target, headerMap, rawHeaders)
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val map = linkedMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = decodeUrlComponent(if (eq >= 0) pair.substring(0, eq) else pair)
            val value = if (eq >= 0) decodeUrlComponent(pair.substring(eq + 1)) else ""
            map[key] = value
        }
        return map
    }

    private fun decodeUrlComponent(raw: String): String =
        runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)

    private fun buildPythonBridgeScript(hostHeader: String?, keyParam: String): String {
        val tunnelHost = hostHeader?.ifBlank { null } ?: "REPLACE_WITH_TRYCLOUDFLARE_HOST"
        val escapedKey = keyParam.ifBlank { if (proxyAuthEnabled) "YOUR_PROXY_PASSWORD" else "" }
        return """
            #!/usr/bin/env python3
            # FlareGate local HTTP/HTTPS CONNECT proxy -> Cloudflare WebSocket tunnel bridge
            import base64, hashlib, os, socket, ssl, sys, threading, urllib.parse

            TUNNEL_HOST = sys.argv[1] if len(sys.argv) > 1 else "$tunnelHost"
            PROXY_KEY = "$escapedKey"
            LISTEN_PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8888

            def open_ws_tunnel(target):
                raw = socket.create_connection((TUNNEL_HOST, 443), timeout=15)
                ws = ssl.create_default_context().wrap_socket(raw, server_hostname=TUNNEL_HOST)
                nonce = base64.b64encode(os.urandom(16)).decode()
                q = f"target={urllib.parse.quote(target)}" + (f"&key={urllib.parse.quote(PROXY_KEY)}" if PROXY_KEY else "")
                req = (
                    f"GET /_ws_tunnel?{q} HTTP/1.1\r\n"
                    f"Host: {TUNNEL_HOST}\r\n"
                    f"Upgrade: websocket\r\n"
                    f"Connection: Upgrade\r\n"
                    f"Sec-WebSocket-Key: {nonce}\r\n"
                    f"Sec-WebSocket-Version: 13\r\n\r\n"
                ).encode()
                ws.sendall(req)
                buf = b""
                while b"\r\n\r\n" not in buf:
                    chunk = ws.recv(4096)
                    if not chunk: raise RuntimeError("Handshake EOF")
                    buf += chunk
                if b" 101 " not in buf.split(b"\r\n", 1)[0]:
                    raise RuntimeError(buf.decode(errors="replace"))
                return ws, buf.split(b"\r\n\r\n", 1)[1]

            def send_ws_frame(ws, opcode, data):
                mask = os.urandom(4)
                ln = len(data)
                hdr = bytearray([0x80 | opcode])
                if ln < 126: hdr.append(0x80 | ln)
                elif ln < 65536: hdr.extend([0x80 | 126]) + ln.to_bytes(2, "big")
                else: hdr.extend([0x80 | 127]) + ln.to_bytes(8, "big")
                hdr.extend(mask)
                masked = bytes(b ^ mask[i & 3] for i, b in enumerate(data))
                ws.sendall(bytes(hdr) + masked)

            def recv_exact(sock, n, leftover):
                out = bytearray()
                if leftover:
                    take = min(n, len(leftover))
                    out.extend(leftover[:take])
                    del leftover[:take]
                while len(out) < n:
                    c = sock.recv(n - len(out))
                    if not c: return None
                    out.extend(c)
                return bytes(out)

            def handle_client(conn):
                try:
                    buf = b""
                    while b"\r\n\r\n" not in buf:
                        c = conn.recv(4096)
                        if not c: return
                        buf += c
                    head, rest = buf.split(b"\r\n\r\n", 1)
                    first = head.decode(errors="replace").split("\r\n")[0].split(" ")
                    method, target = first[0], first[1]
                    if method.upper() == "CONNECT":
                        ws, ws_rest = open_ws_tunnel(target)
                        conn.sendall(b"HTTP/1.1 200 Connection Established\r\n\r\n")
                        if rest: send_ws_frame(ws, 0x2, rest)
                    else:
                        u = urllib.parse.urlsplit(target)
                        hp = f"{u.hostname}:{u.port or (443 if u.scheme=='https' else 80)}"
                        ws, ws_rest = open_ws_tunnel(hp)
                        path = (u.path or "/") + (f"?{u.query}" if u.query else "")
                        lines = head.decode(errors="replace").split("\r\n")
                        lines[0] = f"{method} {path} HTTP/1.1"
                        send_ws_frame(ws, 0x2, ("\r\n".join(lines) + "\r\n\r\n").encode() + rest)
                    leftover = bytearray(ws_rest)
                    def up():
                        try:
                            while True:
                                d = conn.recv(16384)
                                if not d: break
                                send_ws_frame(ws, 0x2, d)
                        except Exception: pass
                        finally:
                            try: send_ws_frame(ws, 0x8, b"")
                            except Exception: pass
                    threading.Thread(target=up, daemon=True).start()
                    while True:
                        h = recv_exact(ws, 2, leftover)
                        if not h: break
                        op, ln = h[0] & 0x0F, h[1] & 0x7F
                        if ln == 126: ln = int.from_bytes(recv_exact(ws, 2, leftover), "big")
                        elif ln == 127: ln = int.from_bytes(recv_exact(ws, 8, leftover), "big")
                        if h[1] & 0x80: recv_exact(ws, 4, leftover)
                        payload = recv_exact(ws, ln, leftover) or b""
                        if op in (0, 1, 2) and payload: conn.sendall(payload)
                        elif op == 8: break
                        elif op == 9: send_ws_frame(ws, 0xA, payload)
                except Exception: pass
                finally:
                    try: conn.close()
                    except Exception: pass

            srv = socket.socket()
            srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            srv.bind(("127.0.0.1", LISTEN_PORT))
            srv.listen(64)
            print(f"FlareGate proxy bridge listening on http://127.0.0.1:{LISTEN_PORT} -> wss://{TUNNEL_HOST}/_ws_tunnel")
            while True:
                c, _ = srv.accept()
                threading.Thread(target=handle_client, args=(c,), daemon=True).start()
        """.trimIndent() + "\n"
    }

    private data class HttpRequestHead(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
        val rawHeaders: List<Pair<String, String>>,
    )

    private data class WebSocketFrame(val opcode: Int, val payload: ByteArray)

    private class ChunkedOutputStream(private val target: OutputStream) : OutputStream() {
        private val finished = AtomicBoolean(false)

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            val hex = Integer.toHexString(len).toByteArray(StandardCharsets.US_ASCII)
            target.write(hex)
            target.write(CRLF)
            target.write(b, off, len)
            target.write(CRLF)
        }

        fun finish() {
            if (finished.compareAndSet(false, true)) {
                target.write(ZERO_CHUNK)
                target.flush()
            }
        }
    }

    private class CountingOutputStream(
        out: OutputStream,
        private val counter: AtomicLong,
    ) : FilterOutputStream(out) {
        override fun write(b: Int) {
            out.write(b)
            counter.incrementAndGet()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            counter.addAndGet(len.toLong())
        }
    }

    companion object {
        private const val MAX_HEADER_BYTES = 32_768
        private const val MAX_FORWARD_BODY_BYTES = 16 * 1024 * 1024L
        private const val MAX_ZIP_DEPTH = 16
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private val CRLF = "\r\n".toByteArray(StandardCharsets.US_ASCII)
        private val ZERO_CHUNK = "0\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)

        private val HOP_BY_HOP_HEADERS = setOf(
            "connection",
            "keep-alive",
            "proxy-authenticate",
            "proxy-connection",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade",
        )

        internal fun parseByteRange(rangeHeader: String, totalLength: Long): Pair<Long, Long>? {
            if (!rangeHeader.startsWith("bytes=", ignoreCase = true) || totalLength <= 0L) return null
            val spec = rangeHeader.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val startStr = spec.substring(0, dash).trim()
            val endStr = spec.substring(dash + 1).trim()
            return if (startStr.isEmpty()) {
                val suffix = endStr.toLongOrNull() ?: return null
                if (suffix <= 0L) return null
                val start = (totalLength - suffix).coerceAtLeast(0L)
                start to (totalLength - 1L)
            } else {
                val start = startStr.toLongOrNull() ?: return null
                val end = if (endStr.isEmpty()) totalLength - 1L else endStr.toLongOrNull() ?: return null
                if (start < 0L || end < start || start >= totalLength) return null
                start to end.coerceAtMost(totalLength - 1L)
            }
        }

        internal fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int>? {
            val clean = authority.trim()
            if (clean.isEmpty()) return null
            if (clean.startsWith('[')) {
                val close = clean.indexOf(']')
                if (close <= 1) return null
                val host = clean.substring(1, close)
                val rest = clean.substring(close + 1)
                val port = if (rest.startsWith(':')) rest.substring(1).toIntOrNull() ?: return null else defaultPort
                return if (port in 1..65535) host to port else null
            }
            val colon = clean.lastIndexOf(':')
            if (colon > 0) {
                val host = clean.substring(0, colon)
                val port = clean.substring(colon + 1).toIntOrNull() ?: return null
                return if (port in 1..65535) host to port else null
            }
            return clean to defaultPort
        }

        internal fun computeWebSocketAccept(clientKey: String): String {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest((clientKey.trim() + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
            return Base64.getEncoder().encodeToString(digest)
        }

        internal fun generateRandomPassword(length: Int = 12): String {
            val chars = "abcdefghijkmnpqrstuvwxyz23456789"
            val rng = SecureRandom()
            return buildString(length) {
                repeat(length) { append(chars[rng.nextInt(chars.length)]) }
            }
        }

        private fun writeWebSocketFrame(out: OutputStream, opcode: Int, payload: ByteArray, length: Int) {
            out.write(0x80 or (opcode and 0x0F))
            when {
                length < 126 -> out.write(length)
                length <= 65_535 -> {
                    out.write(126)
                    out.write((length ushr 8) and 0xFF)
                    out.write(length and 0xFF)
                }

                else -> {
                    out.write(127)
                    val lenLong = length.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        out.write(((lenLong ushr shift) and 0xFFL).toInt())
                    }
                }
            }
            if (length > 0) {
                out.write(payload, 0, length)
            }
            out.flush()
        }

        private fun readWebSocketFrame(input: InputStream): WebSocketFrame? {
            val b0 = input.read()
            if (b0 == -1) return null
            val b1 = input.read()
            if (b1 == -1) return null
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                val hi = input.read()
                val lo = input.read()
                if (hi == -1 || lo == -1) return null
                len = ((hi shl 8) or lo).toLong()
            } else if (len == 127L) {
                var acc = 0L
                repeat(8) {
                    val b = input.read()
                    if (b == -1) return null
                    acc = (acc shl 8) or b.toLong()
                }
                len = acc
            }
            if (len < 0L || len > MAX_FORWARD_BODY_BYTES) {
                throw IOException("WebSocket frame too large: $len")
            }
            val maskKey = if (masked) ByteArray(4).also { readFully(input, it) } else null
            val payload = ByteArray(len.toInt())
            readFully(input, payload)
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            }
            return WebSocketFrame(opcode, payload)
        }

        private fun readFully(input: InputStream, dest: ByteArray) {
            var offset = 0
            while (offset < dest.size) {
                val read = input.read(dest, offset, dest.size - offset)
                if (read < 0) throw EOFException("Unexpected EOF reading WebSocket frame")
                offset += read
            }
        }
    }
}
