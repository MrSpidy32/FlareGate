package com.mrspidy32.flaregate.tunnel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mrspidy32.flaregate.FlareGateApp
import com.mrspidy32.flaregate.MainActivity
import com.mrspidy32.flaregate.R
import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelProtocol
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TunnelForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var statusObserverJob: Job? = null
    private var startJob: Job? = null
    private var hasSeenActiveStatus = false

    private val controller: TunnelRuntimeController
        get() = (application as FlareGateApp).runtimeController

    private val preferences
        get() = (application as FlareGateApp).preferencesRepository

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                controller.stop()
                if (!controller.status.value.isRunning) {
                    stopForegroundCompat()
                    stopSelf(startId)
                }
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

                val inlineSettings = extractSettings(intent)
                startJob?.cancel()
                startJob = serviceScope.launch {
                    val settings = inlineSettings ?: preferences.settingsFlow.first()
                    controller.start(settings)
                    ensureStatusObserver(startId)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureStatusObserver(latestStartId: Int) {
        if (statusObserverJob?.isActive == true) return
        statusObserverJob = serviceScope.launch {
            controller.status.collect { status ->
                when (status) {
                    is TunnelStatus.Starting -> {
                        hasSeenActiveStatus = true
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
                        hasSeenActiveStatus = true
                        val subtitle = status.publicUrl ?: if (status.mode == TunnelMode.TOKEN) {
                            "Permanent Cloudflare tunnel active"
                        } else {
                            "Tunnel connected to Cloudflare Edge"
                        }
                        updateNotification(
                            title = "Tunnel live",
                            body = subtitle,
                            publicUrl = status.publicUrl,
                        )
                    }

                    is TunnelStatus.Stopping -> {
                        hasSeenActiveStatus = true
                        updateNotification(
                            title = "Stopping tunnel…",
                            body = "Closing Cloudflare Edge connections",
                        )
                    }

                    is TunnelStatus.Idle, is TunnelStatus.Error -> {
                        if (hasSeenActiveStatus) {
                            stopForegroundCompat()
                            stopSelf(latestStartId)
                        }
                    }
                }
            }
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    private fun ensureNotificationChannel() {
        runCatching {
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
    }

    private fun updateNotification(title: String, body: String, publicUrl: String? = null) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(title, body, publicUrl))
        }
    }

    private fun buildNotification(title: String, body: String, publicUrl: String? = null): Notification {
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

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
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

        if (!publicUrl.isNullOrBlank()) {
            val copyIntent = PendingIntent.getActivity(
                this,
                2,
                Intent(this, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_COPY_URL
                    putExtra(MainActivity.EXTRA_PUBLIC_URL, publicUrl)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, getString(R.string.action_copy_url), copyIntent)
        }

        return builder.build()
    }

    private fun extractSettings(intent: Intent?): TunnelSettings? {
        if (intent == null || !intent.hasExtra(EXTRA_MODE)) return null
        val mode = intent.getStringExtra(EXTRA_MODE)
            ?.let { runCatching { TunnelMode.valueOf(it) }.getOrNull() }
            ?: return null
        val protocol = intent.getStringExtra(EXTRA_PROTOCOL)
            ?.let { runCatching { TunnelProtocol.valueOf(it) }.getOrNull() }
            ?: TunnelProtocol.AUTO
        val legacyHello = intent.getBooleanExtra(EXTRA_USE_HELLO_WORLD, false)
        val originMode = intent.getStringExtra(EXTRA_ORIGIN_MODE)
            ?.let { runCatching { LocalOriginMode.valueOf(it) }.getOrNull() }
            ?: if (legacyHello) LocalOriginMode.HELLO_WORLD else LocalOriginMode.LOCAL_URL

        return TunnelSettings(
            mode = mode,
            localTargetUrl = intent.getStringExtra(EXTRA_LOCAL_TARGET_URL)
                ?: TunnelSettings.DEFAULT_LOCAL_TARGET_URL,
            originMode = originMode,
            sharedUri = intent.getStringExtra(EXTRA_SHARED_URI).orEmpty(),
            sharedDisplayName = intent.getStringExtra(EXTRA_SHARED_NAME).orEmpty(),
            sharedIsDirectory = intent.getBooleanExtra(EXTRA_SHARED_IS_DIR, false),
            proxyAuthEnabled = intent.getBooleanExtra(EXTRA_PROXY_AUTH_ENABLED, false),
            proxyUsername = intent.getStringExtra(EXTRA_PROXY_USERNAME)
                ?: TunnelSettings.DEFAULT_PROXY_USERNAME,
            proxyPassword = intent.getStringExtra(EXTRA_PROXY_PASSWORD).orEmpty(),
            cfToken = intent.getStringExtra(EXTRA_CF_TOKEN).orEmpty(),
            permanentUrlHint = intent.getStringExtra(EXTRA_PERMANENT_URL_HINT).orEmpty(),
            protocol = protocol,
        )
    }

    companion object {
        private const val CHANNEL_ID = "flaregate_tunnel"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "com.mrspidy32.flaregate.action.START_TUNNEL"
        private const val ACTION_STOP = "com.mrspidy32.flaregate.action.STOP_TUNNEL"

        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_LOCAL_TARGET_URL = "extra_local_target_url"
        private const val EXTRA_ORIGIN_MODE = "extra_origin_mode"
        private const val EXTRA_USE_HELLO_WORLD = "extra_use_hello_world"
        private const val EXTRA_SHARED_URI = "extra_shared_uri"
        private const val EXTRA_SHARED_NAME = "extra_shared_name"
        private const val EXTRA_SHARED_IS_DIR = "extra_shared_is_dir"
        private const val EXTRA_PROXY_AUTH_ENABLED = "extra_proxy_auth_enabled"
        private const val EXTRA_PROXY_USERNAME = "extra_proxy_username"
        private const val EXTRA_PROXY_PASSWORD = "extra_proxy_password"
        private const val EXTRA_CF_TOKEN = "extra_cf_token"
        private const val EXTRA_PERMANENT_URL_HINT = "extra_permanent_url_hint"
        private const val EXTRA_PROTOCOL = "extra_protocol"

        fun buildStartIntent(context: Context, settings: TunnelSettings? = null): Intent =
            Intent(context, TunnelForegroundService::class.java).apply {
                action = ACTION_START
                if (settings != null) {
                    putExtra(EXTRA_MODE, settings.mode.name)
                    putExtra(EXTRA_LOCAL_TARGET_URL, settings.localTargetUrl)
                    putExtra(EXTRA_ORIGIN_MODE, settings.originMode.name)
                    putExtra(EXTRA_USE_HELLO_WORLD, settings.useHelloWorldOrigin)
                    putExtra(EXTRA_SHARED_URI, settings.sharedUri)
                    putExtra(EXTRA_SHARED_NAME, settings.sharedDisplayName)
                    putExtra(EXTRA_SHARED_IS_DIR, settings.sharedIsDirectory)
                    putExtra(EXTRA_PROXY_AUTH_ENABLED, settings.proxyAuthEnabled)
                    putExtra(EXTRA_PROXY_USERNAME, settings.proxyUsername)
                    putExtra(EXTRA_PROXY_PASSWORD, settings.proxyPassword)
                    putExtra(EXTRA_CF_TOKEN, settings.cfToken)
                    putExtra(EXTRA_PERMANENT_URL_HINT, settings.permanentUrlHint)
                    putExtra(EXTRA_PROTOCOL, settings.protocol.name)
                }
            }

        fun startTunnel(context: Context, settings: TunnelSettings? = null) {
            val intent = buildStartIntent(context, settings)
            val app = context.applicationContext as? FlareGateApp
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (t: Throwable) {
                if (app != null && settings != null) {
                    app.runtimeController.start(settings)
                } else {
                    throw t
                }
            }
        }

        fun stopTunnel(context: Context) {
            val intent = Intent(context, TunnelForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            val app = context.applicationContext as? FlareGateApp
            try {
                context.startService(intent)
            } catch (_: Throwable) {
                app?.runtimeController?.stop()
            }
        }
    }
}
