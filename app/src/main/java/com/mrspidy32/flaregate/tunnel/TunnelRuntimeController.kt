package com.mrspidy32.flaregate.tunnel

import android.content.Context
import android.net.TrafficStats
import androidx.core.net.toUri
import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMetrics
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelStatus
import com.mrspidy32.flaregate.server.AndroidSafShareProvider
import com.mrspidy32.flaregate.server.EmbeddedOriginServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class TunnelRuntimeController(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow<TunnelStatus>(TunnelStatus.Idle)
    val status: StateFlow<TunnelStatus> = _status.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _metrics = MutableStateFlow(TunnelMetrics())
    val metrics: StateFlow<TunnelMetrics> = _metrics.asStateFlow()

    private val _activeLocalOriginUrl = MutableStateFlow<String?>(null)
    val activeLocalOriginUrl: StateFlow<String?> = _activeLocalOriginUrl.asStateFlow()

    private var activeProcess: Process? = null
    private var readerJob: Job? = null
    private var metricsJob: Job? = null
    private var embeddedServer: EmbeddedOriginServer? = null

    @Volatile
    var onSystemUiRefresh: (() -> Unit)? = null

    @Volatile
    private var stopRequested = false

    fun cloudflaredBinary(): File =
        File(appContext.applicationInfo.nativeLibraryDir, "libcloudflared.so")

    fun isBinaryAvailable(): Boolean {
        val binary = cloudflaredBinary()
        return binary.exists() && binary.canExecute()
    }

    @Synchronized
    fun start(settings: TunnelSettings) {
        if (_status.value.isActiveOrStarting) return

        val binary = cloudflaredBinary()
        if (!binary.exists()) {
            _status.value = TunnelStatus.Error(
                "cloudflared binary is missing from this APK build.",
            )
            return
        }

        if (settings.mode == TunnelMode.TOKEN) {
            val tokenCheck = CloudflaredParser.parseTokenInfo(settings.cfToken)
            if (tokenCheck.isFailure) {
                _status.value = TunnelStatus.Error(
                    tokenCheck.exceptionOrNull()?.message ?: "Invalid Cloudflare tunnel token.",
                )
                return
            }
        }

        if (settings.mode == TunnelMode.QUICK && settings.originMode == LocalOriginMode.FILE_SHARE) {
            if (settings.sharedUri.isBlank()) {
                updateStatus(
                    TunnelStatus.Error("Select a file or folder in Tunnel Settings before starting File Share."),
                )
                return
            }
        }

        stopRequested = false
        _logs.value = emptyList()
        _metrics.value = TunnelMetrics()
        _activeLocalOriginUrl.value = null
        updateStatus(TunnelStatus.Starting(settings.mode))

        readerJob = scope.launch {
            launchAndMonitorProcess(binary, settings)
        }
    }

    @Synchronized
    fun stop() {
        val process = activeProcess
        if (process == null) {
            metricsJob?.cancel()
            metricsJob = null
            stopEmbeddedServer()
            if (_status.value !is TunnelStatus.Error) {
                updateStatus(TunnelStatus.Idle)
            }
            return
        }

        stopRequested = true
        updateStatus(TunnelStatus.Stopping)
        appendLog("Stopping Cloudflare tunnel...")

        scope.launch {
            try {
                process.destroy()
                if (!process.waitFor(3, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                }
            } catch (_: Exception) {
                runCatching { process.destroyForcibly() }
            }
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun clearError() {
        if (_status.value is TunnelStatus.Error) {
            updateStatus(TunnelStatus.Idle)
        }
    }

    private fun startEmbeddedOriginIfNeeded(settings: TunnelSettings): EmbeddedOriginServer? {
        if (settings.mode != TunnelMode.QUICK) return null
        return when (settings.originMode) {
            LocalOriginMode.FILE_SHARE -> {
                val uri = settings.sharedUri.toUri()
                val provider = AndroidSafShareProvider(
                    context = appContext,
                    rootUri = uri,
                    rootName = settings.sharedDisplayName.ifBlank { "Shared" },
                    isDirectory = settings.sharedIsDirectory,
                )
                val server = EmbeddedOriginServer(
                    mode = LocalOriginMode.FILE_SHARE,
                    shareProvider = provider,
                    onLog = ::appendLog,
                )
                val port = server.start(0)
                embeddedServer = server
                _activeLocalOriginUrl.value = server.baseUrl
                appendLog("Embedded file share server listening on ${server.baseUrl} (${provider.rootName})")
                server
            }

            LocalOriginMode.HTTP_PROXY -> {
                val server = EmbeddedOriginServer(
                    mode = LocalOriginMode.HTTP_PROXY,
                    proxyAuthEnabled = settings.proxyAuthEnabled,
                    proxyUsername = settings.proxyUsername,
                    proxyPassword = settings.proxyPassword,
                    onLog = ::appendLog,
                )
                val port = server.start(0)
                embeddedServer = server
                _activeLocalOriginUrl.value = server.baseUrl
                appendLog("Embedded HTTP proxy gateway listening on ${server.baseUrl} (port=$port)")
                server
            }

            LocalOriginMode.LOCAL_URL, LocalOriginMode.HELLO_WORLD -> null
        }
    }

    private fun stopEmbeddedServer() {
        runCatching { embeddedServer?.stop() }
        embeddedServer = null
        _activeLocalOriginUrl.value = null
    }

    private suspend fun CoroutineScope.launchAndMonitorProcess(
        binary: File,
        settings: TunnelSettings,
    ) {
        val localServer = try {
            startEmbeddedOriginIfNeeded(settings)
        } catch (t: Throwable) {
            updateStatus(
                TunnelStatus.Error(
                    "Failed to start local ${settings.originMode.label} server: ${t.message ?: t::class.simpleName}",
                ),
            )
            return
        }

        val cmd = CloudflaredParser.buildCommandArgs(
            binaryPath = binary.absolutePath,
            settings = settings,
            overrideLocalOriginUrl = localServer?.baseUrl,
        )
        val dnsServers = AndroidNetworkEnv.resolveDnsServers(appContext)
        val caBundle = AndroidNetworkEnv.ensureCaBundleFile(appContext)

        appendLog("Starting cloudflared (${settings.mode.name.lowercase()} mode, protocol=${settings.protocol.cliFlag})")
        appendLog("DNS servers: $dnsServers")

        val uid = android.os.Process.myUid()
        val baselineRx = readUidRxBytes(uid)
        val baselineTx = readUidTxBytes(uid)

        val process = try {
            appContext.filesDir.mkdirs()
            appContext.cacheDir.mkdirs()
            ProcessBuilder(cmd).apply {
                directory(appContext.filesDir)
                redirectErrorStream(true)
                environment().apply {
                    put("HOME", appContext.filesDir.absolutePath)
                    put("TMPDIR", appContext.cacheDir.absolutePath)
                    put("NO_AUTOUPDATE", "true")
                    put("CLOUDFLARED_DNS_SERVERS", dnsServers)
                    put("QUIC_GO_DISABLE_RECEIVE_BUFFER_WARNING", "true")
                    put("QUIC_GO_DISABLE_ECN", "1")
                    if (caBundle != null) {
                        put("SSL_CERT_FILE", caBundle.absolutePath)
                    }
                    put(
                        "SSL_CERT_DIR",
                        "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts:/data/misc/keychain/certs-added",
                    )
                }
            }.start()
        } catch (t: Throwable) {
            stopEmbeddedServer()
            updateStatus(
                TunnelStatus.Error(
                    "Failed to launch cloudflared: ${t.message ?: t::class.simpleName ?: "unknown error"}",
                ),
            )
            return
        }

        activeProcess = process
        var discoveredUrl: String? = if (settings.mode == TunnelMode.TOKEN) {
            CloudflaredParser.normalizeOptionalPublicUrl(settings.permanentUrlHint).ifBlank { null }
        } else {
            null
        }
        var edgeRegistered = false
        var metricsHostPort = DEFAULT_METRICS_HOST_PORT
        var observedEdgeLocation = ""
        var observedProtocol = ""

        metricsJob?.cancel()
        metricsJob = launch {
            var pollCount = 0
            while (isActive && activeProcess === process && !stopRequested) {
                delay(METRICS_POLL_INTERVAL_MS)
                if (_status.value is TunnelStatus.Connected) {
                    val prevBytes = _metrics.value.totalBytes
                    pollAndPublishMetrics(
                        metricsHostPort = metricsHostPort,
                        fallbackEdge = observedEdgeLocation,
                        fallbackProtocol = observedProtocol,
                        uid = uid,
                        baselineRx = baselineRx,
                        baselineTx = baselineTx,
                        localServer = localServer,
                    )
                    pollCount++
                    if (pollCount % 5 == 0 || (prevBytes == 0L && _metrics.value.totalBytes > 0L)) {
                        runCatching { onSystemUiRefresh?.invoke() }
                    }
                }
            }
        }

        try {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (isActive) {
                    val line = reader.readLine() ?: break
                    appendLog(line)

                    CloudflaredMetricsParser.parseMetricsHostPort(line)?.let { hostPort ->
                        metricsHostPort = hostPort
                    }
                    CloudflaredMetricsParser.parseEdgeLocationFromLog(line)?.let { loc ->
                        observedEdgeLocation = loc
                    }
                    CloudflaredMetricsParser.parseProtocolFromLog(line)?.let { proto ->
                        observedProtocol = proto
                    }

                    if (settings.mode == TunnelMode.QUICK) {
                        val quickUrl = CloudflaredParser.parseQuickTunnelUrl(line)
                        if (quickUrl != null) {
                            discoveredUrl = quickUrl
                            updateConnectedIfNeeded(settings.mode, discoveredUrl)
                        }
                    }

                    if (CloudflaredParser.isTunnelConnectedLog(line)) {
                        edgeRegistered = true
                        updateConnectedIfNeeded(settings.mode, discoveredUrl)
                        _metrics.update {
                            it.copy(
                                edgeLocation = observedEdgeLocation.ifBlank { it.edgeLocation },
                                protocol = observedProtocol.ifBlank { it.protocol },
                            )
                        }
                        onSystemUiRefresh?.invoke()
                    }
                }
            }
        } catch (t: Throwable) {
            if (!stopRequested) {
                appendLog("Stream error: ${t.message}")
            }
        } finally {
            metricsJob?.cancel()
            metricsJob = null
            stopEmbeddedServer()

            val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
            activeProcess = null

            if (stopRequested) {
                appendLog("Tunnel stopped cleanly.")
                updateStatus(TunnelStatus.Idle)
            } else if (!edgeRegistered && discoveredUrl == null) {
                updateStatus(
                    TunnelStatus.Error(
                        CloudflaredParser.extractFriendlyError(_logs.value.takeLast(25), exitCode),
                    ),
                )
            } else if (exitCode == 0) {
                updateStatus(TunnelStatus.Idle)
            } else {
                updateStatus(
                    TunnelStatus.Error(
                        CloudflaredParser.extractFriendlyError(_logs.value.takeLast(25), exitCode),
                    ),
                )
            }
        }
    }

    private fun pollAndPublishMetrics(
        metricsHostPort: String,
        fallbackEdge: String,
        fallbackProtocol: String,
        uid: Int,
        baselineRx: Long,
        baselineTx: Long,
        localServer: EmbeddedOriginServer?,
    ) {
        val body = runCatching {
            val conn = (URL("http://$metricsHostPort/metrics").openConnection() as HttpURLConnection).apply {
                connectTimeout = 1_000
                readTimeout = 1_500
                useCaches = false
            }
            try {
                if (conn.responseCode == 200) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()

        val uidRx = readUidRxBytes(uid)
        val uidTx = readUidTxBytes(uid)
        val deltaRx = if (baselineRx >= 0L && uidRx >= baselineRx) uidRx - baselineRx else 0L
        val deltaTx = if (baselineTx >= 0L && uidTx >= baselineTx) uidTx - baselineTx else 0L

        val srvIn = localServer?.bytesIn?.get() ?: 0L
        val srvOut = localServer?.bytesOut?.get() ?: 0L
        val srvReqs = localServer?.requestsServed?.get() ?: 0L

        val parsed = if (body != null) {
            CloudflaredMetricsParser.parsePrometheus(
                metricsBody = body,
                fallbackEdgeLocation = fallbackEdge,
                fallbackProtocol = fallbackProtocol,
                uidDeltaRxBytes = if (deltaRx > 0L) deltaRx else srvIn,
                uidDeltaTxBytes = if (deltaTx > 0L) deltaTx else srvOut,
                serverRequests = srvReqs,
            )
        } else {
            TunnelMetrics(
                edgeLocation = fallbackEdge,
                protocol = fallbackProtocol,
                totalRequests = srvReqs,
                rxBytes = if (deltaRx > 0L) deltaRx else srvIn,
                txBytes = if (deltaTx > 0L) deltaTx else srvOut,
                serverRequests = srvReqs,
                isUidTrafficFallback = (deltaRx + deltaTx) > 0L,
            )
        }
        _metrics.value = parsed
    }

    private fun readUidRxBytes(uid: Int): Long =
        runCatching { TrafficStats.getUidRxBytes(uid) }.getOrDefault(-1L)

    private fun readUidTxBytes(uid: Int): Long =
        runCatching { TrafficStats.getUidTxBytes(uid) }.getOrDefault(-1L)

    private fun updateConnectedIfNeeded(mode: TunnelMode, url: String?) {
        val current = _status.value
        if (current is TunnelStatus.Connected) {
            if (url != null && current.publicUrl != url) {
                updateStatus(current.copy(publicUrl = url))
            }
        } else if (!stopRequested) {
            updateStatus(
                TunnelStatus.Connected(
                    mode = mode,
                    publicUrl = url,
                    connectedAtEpochMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    private fun updateStatus(next: TunnelStatus) {
        val changed = _status.value != next
        _status.value = next
        if (changed) {
            runCatching { onSystemUiRefresh?.invoke() }
        }
    }

    private fun appendLog(line: String) {
        _logs.update { current ->
            val next = if (current.size >= MAX_LOG_LINES) {
                current.drop(current.size - MAX_LOG_LINES + 1)
            } else {
                current
            }
            next + line
        }
    }

    companion object {
        private const val MAX_LOG_LINES = 250
        private const val METRICS_POLL_INTERVAL_MS = 2_000L
        private const val DEFAULT_METRICS_HOST_PORT = "127.0.0.1:20241"
    }
}
