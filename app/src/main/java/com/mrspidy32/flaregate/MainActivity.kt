package com.mrspidy32.flaregate

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import com.mrspidy32.flaregate.model.TunnelMode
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
                        val readyToStart = uiState.settings.mode == TunnelMode.QUICK ||
                            uiState.tokenInfo != null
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
                    onDismissError = viewModel::dismissError,
                    onDismissCrashReport = viewModel::dismissCrashReport,
                    onClearLogs = viewModel::clearLogs,
                )
            }
        }
    }
}
