package com.mrspidy32.flaregate.tunnel

import android.content.Context
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class TunnelRuntimeController(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow<TunnelStatus>(TunnelStatus.Idle)
    val status: StateFlow<TunnelStatus> = _status.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private var activeProcess: Process? = null
    private var readerJob: Job? = null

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

        stopRequested = false
        _logs.value = emptyList()
        _status.value = TunnelStatus.Starting(settings.mode)

        readerJob = scope.launch {
            launchAndMonitorProcess(binary, settings)
        }
    }

    @Synchronized
    fun stop() {
        val process = activeProcess
        if (process == null) {
            if (_status.value !is TunnelStatus.Error) {
                _status.value = TunnelStatus.Idle
            }
            return
        }

        stopRequested = true
        _status.value = TunnelStatus.Stopping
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
            _status.value = TunnelStatus.Idle
        }
    }

    private suspend fun CoroutineScope.launchAndMonitorProcess(
        binary: File,
        settings: TunnelSettings,
    ) {
        val cmd = CloudflaredParser.buildCommandArgs(binary.absolutePath, settings)
        val dnsServers = AndroidNetworkEnv.resolveDnsServers(appContext)
        val caBundle = AndroidNetworkEnv.ensureCaBundleFile(appContext)

        appendLog("Starting cloudflared (${settings.mode.name.lowercase()} mode, protocol=${settings.protocol.cliFlag})")
        appendLog("DNS servers: $dnsServers")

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
            _status.value = TunnelStatus.Error(
                "Failed to launch cloudflared: ${t.message ?: t::class.simpleName ?: "unknown error"}",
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

        try {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (isActive) {
                    val line = reader.readLine() ?: break
                    appendLog(line)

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
                    }
                }
            }
        } catch (t: Throwable) {
            if (!stopRequested) {
                appendLog("Stream error: ${t.message}")
            }
        } finally {
            val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
            activeProcess = null

            if (stopRequested) {
                appendLog("Tunnel stopped cleanly.")
                _status.value = TunnelStatus.Idle
            } else if (!edgeRegistered && discoveredUrl == null) {
                _status.value = TunnelStatus.Error(
                    CloudflaredParser.extractFriendlyError(_logs.value.takeLast(25), exitCode),
                )
            } else if (exitCode == 0) {
                _status.value = TunnelStatus.Idle
            } else {
                _status.value = TunnelStatus.Error(
                    CloudflaredParser.extractFriendlyError(_logs.value.takeLast(25), exitCode),
                )
            }
        }
    }

    private fun updateConnectedIfNeeded(mode: TunnelMode, url: String?) {
        val current = _status.value
        if (current is TunnelStatus.Connected) {
            if (url != null && current.publicUrl != url) {
                _status.value = current.copy(publicUrl = url)
            }
        } else if (!stopRequested) {
            _status.value = TunnelStatus.Connected(
                mode = mode,
                publicUrl = url,
                connectedAtEpochMs = System.currentTimeMillis(),
            )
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
    }
}
