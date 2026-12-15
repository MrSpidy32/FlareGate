package com.mrspidy32.flaregate.system

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.mrspidy32.flaregate.FlareGateApp
import com.mrspidy32.flaregate.MainActivity
import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMetrics
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelStatus
import com.mrspidy32.flaregate.server.ShareWebUiRenderer
import com.mrspidy32.flaregate.tunnel.CloudflaredParser
import com.mrspidy32.flaregate.tunnel.TunnelForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

class FlareGateWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FlareGateWidget()
}

class FlareGateWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? FlareGateApp
        val status = app?.runtimeController?.status?.value ?: TunnelStatus.Idle
        val metrics = app?.runtimeController?.metrics?.value ?: TunnelMetrics()
        val settings = if (app != null) {
            withTimeoutOrNull(400) { app.preferencesRepository.settingsFlow.first() } ?: TunnelSettings()
        } else {
            TunnelSettings()
        }

        provideContent {
            GlanceTheme {
                FlareGateWidgetContent(
                    context = context,
                    status = status,
                    metrics = metrics,
                    settings = settings,
                )
            }
        }
    }
}

@Composable
private fun FlareGateWidgetContent(
    context: Context,
    status: TunnelStatus,
    metrics: TunnelMetrics,
    settings: TunnelSettings,
) {
    val isConnected = status is TunnelStatus.Connected
    val publicUrl = (status as? TunnelStatus.Connected)?.publicUrl
    val statusBadge = when (status) {
        TunnelStatus.Idle -> "Ready"
        is TunnelStatus.Starting -> "Connecting…"
        TunnelStatus.Stopping -> "Stopping…"
        is TunnelStatus.Error -> "Error"
        is TunnelStatus.Connected -> {
            val edge = metrics.edgeLocation.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
            if (edge != null) "Live • $edge" else "Live"
        }
    }

    val subtitleText = when {
        publicUrl != null -> publicUrl
        status is TunnelStatus.Error -> status.message
        settings.mode == TunnelMode.TOKEN -> "Permanent CF Token"
        else -> when (settings.originMode) {
            LocalOriginMode.FILE_SHARE -> "Share: ${settings.sharedDisplayName.ifBlank { "Pick file/folder" }}"
            LocalOriginMode.HTTP_PROXY -> "HTTP Proxy Gateway"
            LocalOriginMode.HELLO_WORLD -> "Demo Origin"
            LocalOriginMode.LOCAL_URL -> "Target: ${settings.localTargetUrl.removePrefix("http://")}"
        }
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.surface)
            .cornerRadius(24.dp)
            .padding(14.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.Vertical.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            Text(
                text = "FlareGate",
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            if (isConnected && metrics.totalBytes > 0L) {
                Text(
                    text = "${ShareWebUiRenderer.formatBytes(metrics.totalBytes)} • ",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    ),
                )
            }
            Text(
                text = statusBadge,
                style = TextStyle(
                    color = if (isConnected) GlanceTheme.colors.primary else GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        Text(
            text = subtitleText,
            style = TextStyle(
                color = if (publicUrl != null) GlanceTheme.colors.primary else GlanceTheme.colors.onSurfaceVariant,
                fontSize = 13.sp,
            ),
            maxLines = 2,
        )

        Spacer(modifier = GlanceModifier.height(10.dp))

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            val toggleText = if (status.isActiveOrStarting) "Stop Tunnel" else "Start Tunnel"
            androidx.glance.Button(
                text = toggleText,
                onClick = actionRunCallback<ToggleTunnelWidgetAction>(),
                modifier = GlanceModifier.defaultWeight(),
            )

            if (publicUrl != null) {
                Spacer(modifier = GlanceModifier.width(8.dp))
                val copyIntent = Intent(context, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_COPY_URL
                    putExtra(MainActivity.EXTRA_PUBLIC_URL, publicUrl)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                androidx.glance.Button(
                    text = "Copy",
                    onClick = actionStartActivity(copyIntent),
                )
            }
        }
    }
}

class ToggleTunnelWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val app = context.applicationContext as? FlareGateApp ?: return
        val status = app.runtimeController.status.value
        if (status.isActiveOrStarting) {
            TunnelForegroundService.stopTunnel(context)
            SystemIntegrationSync.refresh(context)
            return
        }

        val settings = withTimeoutOrNull(400) {
            app.preferencesRepository.settingsFlow.first()
        } ?: TunnelSettings()

        val needsConfig = when (settings.mode) {
            TunnelMode.TOKEN -> CloudflaredParser.parseTokenInfo(settings.cfToken).isFailure
            TunnelMode.QUICK -> settings.originMode == LocalOriginMode.FILE_SHARE && settings.sharedUri.isBlank()
        }
        if (needsConfig) {
            context.startActivity(
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
            )
            return
        }

        try {
            val fgsIntent = TunnelForegroundService.buildStartIntent(context, settings)
            ContextCompat.startForegroundService(context, fgsIntent)
        } catch (_: Throwable) {
            // Android 12+ may restrict starting a FGS from an app widget receiver; hand off to MainActivity.
            context.startActivity(
                Intent(context, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_TOGGLE_FROM_WIDGET
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
            )
        }
        SystemIntegrationSync.refresh(context)
    }
}

object SystemIntegrationSync {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun refresh(context: Context) {
        val appContext = context.applicationContext
        TunnelTileService.requestSync(appContext)
        syncScope.launch {
            runCatching {
                FlareGateWidget().updateAll(appContext)
            }
        }
    }
}
