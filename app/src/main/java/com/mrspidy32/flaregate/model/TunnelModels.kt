package com.mrspidy32.flaregate.model

enum class TunnelMode {
    QUICK,
    TOKEN,
}

enum class LocalOriginMode(val label: String) {
    LOCAL_URL("Port / URL"),
    FILE_SHARE("File Share"),
    HTTP_PROXY("HTTP Proxy"),
    HELLO_WORLD("Demo Page"),
}

enum class TunnelProtocol(val cliFlag: String, val label: String) {
    AUTO("auto", "Auto"),
    HTTP2("http2", "HTTP/2"),
    QUIC("quic", "QUIC"),
}

sealed interface TunnelStatus {
    data object Idle : TunnelStatus
    data class Starting(val mode: TunnelMode) : TunnelStatus
    data class Connected(
        val mode: TunnelMode,
        val publicUrl: String?,
        val connectedAtEpochMs: Long,
    ) : TunnelStatus
    data object Stopping : TunnelStatus
    data class Error(val message: String) : TunnelStatus

    val isRunning: Boolean
        get() = this is Starting || this is Connected || this is Stopping

    val isActiveOrStarting: Boolean
        get() = this is Starting || this is Connected
}

data class TunnelTokenInfo(
    val accountTag: String,
    val tunnelId: String,
)

data class TunnelMetrics(
    val edgeLocation: String = "",
    val protocol: String = "",
    val haConnections: Int = 0,
    val totalRequests: Long = 0L,
    val requestErrors: Long = 0L,
    val concurrentRequests: Int = 0,
    val smoothedRttMs: Int? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val serverRequests: Long = 0L,
    val isUidTrafficFallback: Boolean = false,
) {
    val totalBytes: Long
        get() = (rxBytes + txBytes).coerceAtLeast(0L)

    val errorRatePercent: Double
        get() = if (totalRequests > 0L) (requestErrors.toDouble() / totalRequests) * 100.0 else 0.0
}

data class TunnelSettings(
    val mode: TunnelMode = TunnelMode.QUICK,
    val localTargetUrl: String = DEFAULT_LOCAL_TARGET_URL,
    val originMode: LocalOriginMode = LocalOriginMode.LOCAL_URL,
    val sharedUri: String = "",
    val sharedDisplayName: String = "",
    val sharedIsDirectory: Boolean = false,
    val proxyAuthEnabled: Boolean = false,
    val proxyUsername: String = DEFAULT_PROXY_USERNAME,
    val proxyPassword: String = "",
    val cfToken: String = "",
    val permanentUrlHint: String = "",
    val protocol: TunnelProtocol = TunnelProtocol.AUTO,
) {
    val useHelloWorldOrigin: Boolean
        get() = originMode == LocalOriginMode.HELLO_WORLD

    companion object {
        const val DEFAULT_LOCAL_TARGET_URL = "http://127.0.0.1:8080"
        const val DEFAULT_PROXY_USERNAME = "flaregate"
    }
}

data class TunnelUiState(
    val status: TunnelStatus = TunnelStatus.Idle,
    val settings: TunnelSettings = TunnelSettings(),
    val tokenInfo: TunnelTokenInfo? = null,
    val logs: List<String> = emptyList(),
    val metrics: TunnelMetrics = TunnelMetrics(),
    val activeLocalOriginUrl: String? = null,
    val binaryAvailable: Boolean = true,
    val lastCrashReport: String? = null,
)
