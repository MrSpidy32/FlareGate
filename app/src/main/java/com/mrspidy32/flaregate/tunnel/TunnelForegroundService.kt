package com.mrspidy32.flaregate.tunnel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.mrspidy32.flaregate.FlareGateApp
import com.mrspidy32.flaregate.MainActivity
import com.mrspidy32.flaregate.R
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TunnelForegroundService : LifecycleService() {

    private val controller: TunnelRuntimeController
        get() = (application as FlareGateApp).runtimeController

    private val preferences
        get() = (application as FlareGateApp).preferencesRepository

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()

        lifecycleScope.launch {
            controller.status.collect { status ->
                when (status) {
                    is TunnelStatus.Starting -> {
                        updateNotification(
                            title = "Connecting tunnel…",
                            body = if (status.mode == TunnelMode.TOKEN) {
                                "Authenticating permanent Cloudflare tunnel"
                            } else {
                                "Provisioning temporary trycloudflare.com URL"
                            },
                        )
                    }

                    is TunnelStatus.Connected -> {
                        val subtitle = status.publicUrl ?: if (status.mode == TunnelMode.TOKEN) {
                            "Permanent Cloudflare tunnel active"
                        } else {
                            "Tunnel connected to Cloudflare Edge"
                        }
                        updateNotification(
                            title = "Tunnel live",
                            body = subtitle,
                        )
                    }

                    is TunnelStatus.Stopping -> {
                        updateNotification(
                            title = "Stopping tunnel…",
                            body = "Closing Cloudflare Edge connections",
                        )
                    }

                    is TunnelStatus.Idle, is TunnelStatus.Error -> {
                        ServiceCompat.stopForeground(this@TunnelForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        when (intent?.action) {
            ACTION_STOP -> {
                controller.stop()
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                val initialNotification = buildNotification(
                    title = "Connecting tunnel…",
                    body = "Starting cloudflared runtime",
                )
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotification, fgsType)

                lifecycleScope.launch {
                    val settings: TunnelSettings = preferences.settingsFlow.first()
                    controller.start(settings)
                }
            }
        }
        return START_STICKY
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun updateNotification(title: String, body: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(title, body))
    }

    private fun buildNotification(title: String, body: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TunnelForegroundService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tunnel_tile)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(
                0,
                getString(R.string.action_stop_tunnel),
                stopIntent,
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "flaregate_tunnel"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "com.mrspidy32.flaregate.action.START_TUNNEL"
        private const val ACTION_STOP = "com.mrspidy32.flaregate.action.STOP_TUNNEL"

        fun startTunnel(context: Context) {
            val intent = Intent(context, TunnelForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopTunnel(context: Context) {
            val intent = Intent(context, TunnelForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
