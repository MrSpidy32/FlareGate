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
import com.mrspidy32.flaregate.ui.FlareGateScreen
import com.mrspidy32.flaregate.ui.TunnelViewModel
import com.mrspidy32.flaregate.ui.theme.FlareGateTheme

class MainActivity : ComponentActivity() {

    private val viewModel: TunnelViewModel by viewModels()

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
                    viewModel.toggleTunnel()
                }

                FlareGateScreen(
                    uiState = uiState,
                    onModeChange = viewModel::setMode,
                    onToggleTunnel = {
                        val readyToStart = uiState.settings.mode == com.mrspidy32.flaregate.model.TunnelMode.QUICK ||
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
                            viewModel.toggleTunnel()
                        }
                    },
                    onSaveToken = viewModel::saveTokenSettings,
                    onClearToken = viewModel::clearToken,
                    onSaveQuickOptions = viewModel::saveQuickOptions,
                    onDismissError = viewModel::dismissError,
                    onClearLogs = viewModel::clearLogs,
                )
            }
        }
    }
}
