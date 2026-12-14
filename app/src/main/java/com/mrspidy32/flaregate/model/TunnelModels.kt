package com.mrspidy32.flaregate.model

enum class TunnelMode {
    QUICK,
    TOKEN,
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

data class TunnelSettings(
    val mode: TunnelMode = TunnelMode.QUICK,
    val localTargetUrl: String = DEFAULT_LOCAL_TARGET_URL,
    val useHelloWorldOrigin: Boolean = false,
    val cfToken: String = "",
    val permanentUrlHint: String = "",
    val protocol: TunnelProtocol = TunnelProtocol.AUTO,
) {
    companion object {
        const val DEFAULT_LOCAL_TARGET_URL = "http://127.0.0.1:8080"
    }
}

data class TunnelUiState(
    val status: TunnelStatus = TunnelStatus.Idle,
    val settings: TunnelSettings = TunnelSettings(),
    val tokenInfo: TunnelTokenInfo? = null,
    val logs: List<String> = emptyList(),
    val binaryAvailable: Boolean = true,
    val lastCrashReport: String? = null,
)
