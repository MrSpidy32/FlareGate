package com.mrspidy32.flaregate.system

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.net.toUri
import com.mrspidy32.flaregate.FlareGateApp
import com.mrspidy32.flaregate.MainActivity
import com.mrspidy32.flaregate.R
import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelStatus
import com.mrspidy32.flaregate.tunnel.CloudflaredParser
import com.mrspidy32.flaregate.tunnel.TunnelForegroundService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

class TunnelTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        val action = Runnable {
            val app = application as FlareGateApp
            val status = app.runtimeController.status.value
            if (status.isActiveOrStarting) {
                TunnelForegroundService.stopTunnel(this)
                refreshTileState()
                return@Runnable
            }

            val settings = runBlocking {
                withTimeoutOrNull(400) { app.preferencesRepository.settingsFlow.first() }
            } ?: TunnelSettings()

            val needsConfig = when (settings.mode) {
                TunnelMode.TOKEN -> CloudflaredParser.parseTokenInfo(settings.cfToken).isFailure
                TunnelMode.QUICK -> settings.originMode == LocalOriginMode.FILE_SHARE && settings.sharedUri.isBlank()
            }
            if (needsConfig) {
                openMainActivity()
                return@Runnable
            }

            TunnelForegroundService.startTunnel(this, settings)
            refreshTileState()
        }

        if (isLocked) {
            unlockAndRun(action)
        } else {
            action.run()
        }
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val app = application as? FlareGateApp ?: return
        val status = app.runtimeController.status.value
        val metrics = app.runtimeController.metrics.value

        tile.icon = Icon.createWithResource(this, R.drawable.ic_tunnel_tile)
        tile.label = getString(R.string.app_name)
        tile.state = when (status) {
            is TunnelStatus.Connected, is TunnelStatus.Starting -> Tile.STATE_ACTIVE
            TunnelStatus.Stopping -> Tile.STATE_UNAVAILABLE
            TunnelStatus.Idle, is TunnelStatus.Error -> Tile.STATE_INACTIVE
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (status) {
                is TunnelStatus.Connected -> {
                    val host = status.publicUrl?.let { runCatching { it.toUri().host }.getOrNull() }
                    val edge = metrics.edgeLocation.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
                    host ?: edge?.let { "Live • $it" } ?: "Connected"
                }

                is TunnelStatus.Starting -> "Connecting…"
                TunnelStatus.Stopping -> "Stopping…"
                is TunnelStatus.Error -> "Error • Tap retry"
                TunnelStatus.Idle -> "Start Tunnel"
            }
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openMainActivity() {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                40,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(launchIntent)
        }
    }

    companion object {
        fun requestSync(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, TunnelTileService::class.java),
                )
            }
        }
    }
}
