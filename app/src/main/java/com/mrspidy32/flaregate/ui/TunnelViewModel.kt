package com.mrspidy32.flaregate.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mrspidy32.flaregate.FlareGateApp
import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelProtocol
import com.mrspidy32.flaregate.model.TunnelStatus
import com.mrspidy32.flaregate.model.TunnelUiState
import com.mrspidy32.flaregate.tunnel.CloudflaredParser
import com.mrspidy32.flaregate.tunnel.TunnelForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TunnelViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as FlareGateApp
    private val prefs = app.preferencesRepository
    private val runtime = app.runtimeController
    private val lastCrashReport = MutableStateFlow(app.readLastCrashReport())

    val uiState: StateFlow<TunnelUiState> = combine(
        combine(
            runtime.status,
            prefs.settingsFlow,
            runtime.logs,
            runtime.metrics,
            runtime.activeLocalOriginUrl,
        ) { status, settings, logs, metrics, activeLocalOrigin ->
            val tokenInfo = if (settings.cfToken.isNotBlank()) {
                CloudflaredParser.parseTokenInfo(settings.cfToken).getOrNull()
            } else {
                null
            }
            TunnelUiState(
                status = status,
                settings = settings,
                tokenInfo = tokenInfo,
                logs = logs,
                metrics = metrics,
                activeLocalOriginUrl = activeLocalOrigin,
                binaryAvailable = runtime.isBinaryAvailable(),
            )
        },
        lastCrashReport,
    ) { base, crashReport ->
        base.copy(lastCrashReport = crashReport)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TunnelUiState(
            binaryAvailable = runtime.isBinaryAvailable(),
            lastCrashReport = lastCrashReport.value,
        ),
    )

    fun setMode(mode: TunnelMode) {
        if (uiState.value.status.isRunning) return
        runtime.clearError()
        viewModelScope.launch {
            prefs.updateMode(mode)
        }
    }

    fun toggleTunnel(launchContext: Context = app): Boolean {
        val current = uiState.value
        if (current.status.isActiveOrStarting) {
            TunnelForegroundService.stopTunnel(launchContext)
            return true
        }
        if (current.status is TunnelStatus.Stopping) {
            return true
        }
        if (current.settings.mode == TunnelMode.TOKEN &&
            CloudflaredParser.parseTokenInfo(current.settings.cfToken).isFailure
        ) {
            return false
        }
        if (current.settings.mode == TunnelMode.QUICK &&
            current.settings.originMode == LocalOriginMode.FILE_SHARE &&
            current.settings.sharedUri.isBlank()
        ) {
            return false
        }
        runtime.clearError()
        TunnelForegroundService.startTunnel(launchContext, current.settings)
        return true
    }

    fun saveTokenSettings(
        token: String,
        permanentUrlHint: String,
        switchToTokenMode: Boolean,
    ) {
        runtime.clearError()
        viewModelScope.launch {
            prefs.updateTokenSettings(token, permanentUrlHint)
            if (switchToTokenMode && token.isNotBlank()) {
                prefs.updateMode(TunnelMode.TOKEN)
            }
        }
    }

    fun clearToken() {
        runtime.clearError()
        viewModelScope.launch {
            prefs.clearToken()
        }
    }

    fun saveQuickOptions(
        localTargetUrl: String,
        originMode: LocalOriginMode,
        protocol: TunnelProtocol,
        proxyAuthEnabled: Boolean = false,
        proxyUsername: String = "",
        proxyPassword: String = "",
    ) {
        runtime.clearError()
        viewModelScope.launch {
            prefs.updateQuickOptions(
                localTargetUrl = localTargetUrl,
                originMode = originMode,
                protocol = protocol,
                proxyAuthEnabled = proxyAuthEnabled,
                proxyUsername = proxyUsername,
                proxyPassword = proxyPassword,
            )
        }
    }

    fun saveSharedTarget(
        uri: String,
        displayName: String,
        isDirectory: Boolean,
        activateShareMode: Boolean = true,
    ) {
        runtime.clearError()
        viewModelScope.launch {
            prefs.updateSharedTarget(uri, displayName, isDirectory, activateShareMode)
        }
    }

    fun dismissError() {
        runtime.clearError()
    }

    fun dismissCrashReport() {
        app.clearLastCrashReport()
        lastCrashReport.value = null
    }

    fun clearLogs() {
        runtime.clearLogs()
    }

    companion object {
        /**
         * Avoids ViewModelProvider.AndroidViewModelFactory's static singleton cache so each Activity
         * binds to its own Application instance across process/test lifecycles without reflection.
         */
        fun factory(application: FlareGateApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return TunnelViewModel(application) as T
                }
            }
    }
}
