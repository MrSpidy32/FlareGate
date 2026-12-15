package com.mrspidy32.flaregate

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.tunnel.TunnelForegroundService
import com.mrspidy32.flaregate.ui.FlareGateScreen
import com.mrspidy32.flaregate.ui.TunnelViewModel
import com.mrspidy32.flaregate.ui.theme.FlareGateTheme

class MainActivity : ComponentActivity() {

    private val viewModel: TunnelViewModel by viewModels {
        TunnelViewModel.factory(application as FlareGateApp)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShortcutIntent(intent)

        setContent {
            FlareGateTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                var askedNotif by remember { mutableStateOf(false) }
                val notifLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) {
                    // Post until after ActivityResult delivery finishes so the activity is resumed before starting foreground service.
                    window.decorView.post {
                        viewModel.toggleTunnel(this@MainActivity)
                    }
                }

                FlareGateScreen(
                    uiState = uiState,
                    onModeChange = viewModel::setMode,
                    onToggleTunnel = {
                        val readyToStart = when (uiState.settings.mode) {
                            TunnelMode.TOKEN -> uiState.tokenInfo != null
                            TunnelMode.QUICK -> uiState.settings.originMode != LocalOriginMode.FILE_SHARE ||
                                uiState.settings.sharedUri.isNotBlank()
                        }
                        if (!uiState.status.isActiveOrStarting &&
                            readyToStart &&
                            !askedNotif &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                this,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            askedNotif = true
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            true
                        } else {
                            viewModel.toggleTunnel(this@MainActivity)
                        }
                    },
                    onSaveToken = viewModel::saveTokenSettings,
                    onClearToken = viewModel::clearToken,
                    onSaveQuickOptions = viewModel::saveQuickOptions,
                    onSaveSharedTarget = viewModel::saveSharedTarget,
                    onDismissError = viewModel::dismissError,
                    onDismissCrashReport = viewModel::dismissCrashReport,
                    onClearLogs = viewModel::clearLogs,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    private fun handleShortcutIntent(shortcutIntent: Intent?) {
        when (shortcutIntent?.action) {
            ACTION_COPY_URL -> {
                val url = shortcutIntent.getStringExtra(EXTRA_PUBLIC_URL).orEmpty()
                if (url.isNotBlank()) {
                    val cm = getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("tunnel URL", url))
                    Toast.makeText(this, "Copied tunnel URL", Toast.LENGTH_SHORT).show()
                }
            }

            ACTION_TOGGLE_FROM_WIDGET -> {
                window.decorView.post {
                    val app = application as FlareGateApp
                    if (app.runtimeController.status.value.isActiveOrStarting) {
                        TunnelForegroundService.stopTunnel(this)
                    } else {
                        TunnelForegroundService.startTunnel(this)
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_COPY_URL = "com.mrspidy32.flaregate.action.COPY_URL"
        const val ACTION_TOGGLE_FROM_WIDGET = "com.mrspidy32.flaregate.action.TOGGLE_FROM_WIDGET"
        const val EXTRA_PUBLIC_URL = "extra_public_url"
    }
}
