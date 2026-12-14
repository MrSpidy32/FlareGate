package com.mrspidy32.flaregate.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelProtocol
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelStatus
import com.mrspidy32.flaregate.model.TunnelTokenInfo
import com.mrspidy32.flaregate.model.TunnelUiState
import com.mrspidy32.flaregate.tunnel.CloudflaredParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FlareGateScreen(
    uiState: TunnelUiState,
    onModeChange: (TunnelMode) -> Unit,
    onToggleTunnel: () -> Boolean,
    onSaveToken: (token: String, urlHint: String, switchToToken: Boolean) -> Unit,
    onClearToken: () -> Unit,
    onSaveQuickOptions: (targetUrl: String, useHelloWorld: Boolean, protocol: TunnelProtocol) -> Unit,
    onDismissError: () -> Unit,
    onDismissCrashReport: () -> Unit = {},
    onClearLogs: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showConfigSheet by rememberSaveable { mutableStateOf(false) }
    var focusTokenTab by rememberSaveable { mutableStateOf(false) }
    var showLogsSheet by rememberSaveable { mutableStateOf(false) }

    fun showMessage(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        showMessage("Copied $label")
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            FlareGateTopBar(
                status = uiState.status,
                logCount = uiState.logs.size,
                onOpenLogs = { showLogsSheet = true },
                onOpenSettings = {
                    focusTokenTab = uiState.settings.mode == TunnelMode.TOKEN
                    showConfigSheet = true
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            ModeSelectorGroup(
                selectedMode = uiState.settings.mode,
                hasValidToken = uiState.tokenInfo != null,
                enabled = !uiState.status.isRunning,
                onSelectMode = { mode ->
                    onModeChange(mode)
                    if (mode == TunnelMode.TOKEN && uiState.tokenInfo == null) {
                        focusTokenTab = true
                        showConfigSheet = true
                    }
                },
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    CenterTunnelToggle(
                        status = uiState.status,
                        mode = uiState.settings.mode,
                        binaryAvailable = uiState.binaryAvailable,
                        onToggle = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val startedOrStopped = onToggleTunnel()
                            if (!startedOrStopped) {
                                focusTokenTab = true
                                showConfigSheet = true
                                showMessage("Add a Cloudflare tunnel token to connect")
                            }
                        },
                    )

                    AnimatedVisibility(
                        visible = uiState.status is TunnelStatus.Connected,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        val connected = uiState.status as? TunnelStatus.Connected
                        if (connected != null) {
                            LiveUrlCard(
                                connected = connected,
                                tokenInfo = uiState.tokenInfo,
                                onCopy = { url -> copyToClipboard("tunnel URL", url) },
                                onOpen = { url -> openUrlInBrowser(context, url) },
                                onShare = { url -> shareUrl(context, url) },
                                onEditPermanentUrl = {
                                    focusTokenTab = true
                                    showConfigSheet = true
                                },
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = uiState.status is TunnelStatus.Error,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        val err = uiState.status as? TunnelStatus.Error
                        if (err != null) {
                            ErrorBannerCard(
                                message = err.message,
                                actionLabel = "Inspect logs",
                                onDismiss = onDismissError,
                                onAction = { showLogsSheet = true },
                            )
                        }
                    }

                    val crashReport = uiState.lastCrashReport
                    AnimatedVisibility(
                        visible = crashReport != null && uiState.status !is TunnelStatus.Error,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        if (crashReport != null) {
                            val summary = crashReport.lineSequence()
                                .drop(1)
                                .firstOrNull { it.isNotBlank() }
                                ?.take(120)
                                ?: "Unexpected error recorded"
                            ErrorBannerCard(
                                message = "Previous crash captured: $summary",
                                actionLabel = "Copy crash trace",
                                onDismiss = onDismissCrashReport,
                                onAction = {
                                    copyToClipboard("crash trace", crashReport)
                                    onDismissCrashReport()
                                },
                            )
                        }
                    }
                }
            }

            BottomQuickDock(
                settings = uiState.settings,
                tokenInfo = uiState.tokenInfo,
                locked = uiState.status.isRunning,
                onEditOrigin = {
                    focusTokenTab = false
                    showConfigSheet = true
                },
                onEditToken = {
                    focusTokenTab = true
                    showConfigSheet = true
                },
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showConfigSheet) {
        TunnelConfigSheet(
            settings = uiState.settings,
            initialFocusToken = focusTokenTab,
            locked = uiState.status.isRunning,
            onDismiss = { showConfigSheet = false },
            onSaveToken = { token, hint ->
                onSaveToken(token, hint, true)
                showConfigSheet = false
                showMessage("Cloudflare token saved")
            },
            onClearToken = {
                onClearToken()
                showMessage("Cloudflare token removed")
            },
            onSaveQuickOptions = { targetUrl, helloWorld, protocol ->
                onSaveQuickOptions(targetUrl, helloWorld, protocol)
                showConfigSheet = false
                showMessage("Tunnel options updated")
            },
        )
    }

    if (showLogsSheet) {
        TunnelLogsSheet(
            logs = uiState.logs,
            onDismiss = { showLogsSheet = false },
            onCopyAll = {
                copyToClipboard("cloudflared logs", uiState.logs.joinToString("\n"))
            },
            onClear = onClearLogs,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlareGateTopBar(
    status: TunnelStatus,
    logCount: Int,
    onOpenLogs: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    CenterAlignedTopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
        ),
        navigationIcon = {
            IconButton(onClick = onOpenLogs) {
                Icon(
                    imageVector = Icons.Rounded.Terminal,
                    contentDescription = "Tunnel Logs ($logCount)",
                )
            }
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "FlareGate",
                    style = MaterialTheme.typography.titleLarge,
                )
                val statusLabel = when (status) {
                    TunnelStatus.Idle -> "Ready"
                    is TunnelStatus.Starting -> "Connecting…"
                    is TunnelStatus.Connected -> "Live on Cloudflare Edge"
                    TunnelStatus.Stopping -> "Disconnecting…"
                    is TunnelStatus.Error -> "Attention needed"
                }
                val dotColor by animateColorAsState(
                    targetValue = when (status) {
                        TunnelStatus.Idle -> MaterialTheme.colorScheme.outline
                        is TunnelStatus.Starting, TunnelStatus.Stopping -> MaterialTheme.colorScheme.tertiary
                        is TunnelStatus.Connected -> Color(0xFF1E9E5A)
                        is TunnelStatus.Error -> MaterialTheme.colorScheme.error
                    },
                    label = "statusDot",
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        actions = {
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Tunnel Settings & CF Token",
                )
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ModeSelectorGroup(
    selectedMode: TunnelMode,
    hasValidToken: Boolean,
    enabled: Boolean,
    onSelectMode: (TunnelMode) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(
            ButtonGroupDefaults.ConnectedSpaceBetween,
            Alignment.CenterHorizontally,
        ),
    ) {
        ToggleButton(
            checked = selectedMode == TunnelMode.QUICK,
            onCheckedChange = { if (it) onSelectMode(TunnelMode.QUICK) },
            enabled = enabled,
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
        ) {
            Icon(
                imageVector = Icons.Rounded.Bolt,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Temporary URL")
        }

        ToggleButton(
            checked = selectedMode == TunnelMode.TOKEN,
            onCheckedChange = { if (it) onSelectMode(TunnelMode.TOKEN) },
            enabled = enabled,
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
        ) {
            Icon(
                imageVector = Icons.Rounded.Key,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (hasValidToken) "Permanent" else "CF Token")
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CenterTunnelToggle(
    status: TunnelStatus,
    mode: TunnelMode,
    binaryAvailable: Boolean,
    onToggle: () -> Unit,
) {
    val isConnected = status is TunnelStatus.Connected
    val isConnecting = status is TunnelStatus.Starting || status is TunnelStatus.Stopping

    val cornerRadius by animateDpAsState(
        targetValue = when {
            isConnected -> 44.dp
            isConnecting -> 56.dp
            else -> 104.dp
        },
        animationSpec = MaterialTheme.motionScheme.slowSpatialSpec(),
        label = "toggleCorner",
    )

    val scale by animateFloatAsState(
        targetValue = if (isConnected) 1.03f else 1f,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "toggleScale",
    )

    val containerColor by animateColorAsState(
        targetValue = when {
            isConnected -> MaterialTheme.colorScheme.primary
            isConnecting -> MaterialTheme.colorScheme.primaryContainer
            status is TunnelStatus.Error -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "toggleContainer",
    )

    val contentColor by animateColorAsState(
        targetValue = when {
            isConnected -> MaterialTheme.colorScheme.onPrimary
            isConnecting -> MaterialTheme.colorScheme.onPrimaryContainer
            status is TunnelStatus.Error -> MaterialTheme.colorScheme.onErrorContainer
            else -> MaterialTheme.colorScheme.onSurface
        },
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "toggleContent",
    )

    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(status) {
        if (status is TunnelStatus.Connected) {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - status.connectedAtEpochMs) / 1000L).coerceAtLeast(0L)
                delay(1_000L)
            }
        } else {
            elapsedSec = 0L
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier.size(236.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isConnected) {
                CircularWavyProgressIndicator(
                    progress = { 1f },
                    modifier = Modifier.size(232.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                    trackColor = Color.Transparent,
                    wavelength = 24.dp,
                    waveSpeed = 16.dp,
                )
            } else if (isConnecting) {
                CircularWavyProgressIndicator(
                    modifier = Modifier.size(232.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
            }

            Surface(
                modifier = Modifier
                    .size(192.dp)
                    .scale(scale)
                    .clip(RoundedCornerShape(cornerRadius))
                    .clickable(enabled = binaryAvailable, onClick = onToggle),
                shape = RoundedCornerShape(cornerRadius),
                color = containerColor,
                contentColor = contentColor,
                tonalElevation = if (isConnected) 8.dp else 2.dp,
                shadowElevation = if (isConnected) 12.dp else 2.dp,
                border = if (!isConnected && !isConnecting) {
                    BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant)
                } else {
                    null
                },
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    val visualStage = when (status) {
                        TunnelStatus.Idle, is TunnelStatus.Error -> ToggleVisualStage.IDLE
                        is TunnelStatus.Starting -> ToggleVisualStage.CONNECTING
                        TunnelStatus.Stopping -> ToggleVisualStage.STOPPING
                        is TunnelStatus.Connected -> ToggleVisualStage.CONNECTED
                    }
                    AnimatedContent(
                        targetState = visualStage,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "toggleInner",
                    ) { stage ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when (stage) {
                                ToggleVisualStage.CONNECTING, ToggleVisualStage.STOPPING -> {
                                    LoadingIndicator(
                                        modifier = Modifier.size(48.dp),
                                        color = contentColor,
                                    )
                                    Text(
                                        text = if (stage == ToggleVisualStage.STOPPING) "Stopping" else "Connecting",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }

                                ToggleVisualStage.CONNECTED -> {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = "Stop Tunnel",
                                        modifier = Modifier.size(46.dp),
                                    )
                                    Text(
                                        text = formatDuration(elapsedSec),
                                        style = MaterialTheme.typography.headlineMedium,
                                    )
                                    Text(
                                        text = "Tap to stop",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = contentColor.copy(alpha = 0.85f),
                                    )
                                }

                                ToggleVisualStage.IDLE -> {
                                    Icon(
                                        imageVector = Icons.Rounded.PowerSettingsNew,
                                        contentDescription = "Start Tunnel",
                                        modifier = Modifier.size(50.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = "Start Tunnel",
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    Text(
                                        text = if (mode == TunnelMode.QUICK) {
                                            "Temporary URL"
                                        } else {
                                            "Permanent Token"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!binaryAvailable) {
            Text(
                text = "cloudflared native binary not packaged for this ABI.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LiveUrlCard(
    connected: TunnelStatus.Connected,
    tokenInfo: TunnelTokenInfo?,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onEditPermanentUrl: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                ) {
                    Text(
                        text = if (connected.mode == TunnelMode.QUICK) {
                            "Temporary URL"
                        } else {
                            "Permanent Tunnel"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }

                if (connected.mode == TunnelMode.TOKEN && tokenInfo != null) {
                    Text(
                        text = "ID ${tokenInfo.tunnelId.take(8)}…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            val publicUrl = connected.publicUrl
            if (publicUrl != null) {
                Text(
                    text = publicUrl,
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onCopy(publicUrl) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy URL")
                    }

                    FilledTonalIconButton(onClick = { onShare(publicUrl) }) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share URL")
                    }

                    FilledIconButton(
                        onClick = { onOpen(publicUrl) },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        ),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open URL")
                    }
                }
            } else {
                Text(
                    text = if (connected.mode == TunnelMode.TOKEN) {
                        "Connected via your Cloudflare token. Traffic routes to the hostnames configured in Zero Trust."
                    } else {
                        "Connected to Cloudflare Edge. Waiting for tunnel URL…"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (connected.mode == TunnelMode.TOKEN) {
                    TextButton(onClick = onEditPermanentUrl) {
                        Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add permanent URL bookmark")
                    }
                }
            }
        }
    }
}

private enum class ToggleVisualStage {
    IDLE,
    CONNECTING,
    STOPPING,
    CONNECTED,
}

@Composable
private fun ErrorBannerCard(
    message: String,
    actionLabel: String,
    onDismiss: () -> Unit,
    onAction: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.ErrorOutline, contentDescription = null)
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss")
                }
            }
            TextButton(
                onClick = onAction,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun BottomQuickDock(
    settings: TunnelSettings,
    tokenInfo: TunnelTokenInfo?,
    locked: Boolean,
    onEditOrigin: () -> Unit,
    onEditToken: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = onEditOrigin,
                enabled = !locked,
                label = {
                    val targetSummary = if (settings.mode == TunnelMode.TOKEN) {
                        "Protocol: ${settings.protocol.label}"
                    } else if (settings.useHelloWorldOrigin) {
                        "Origin: Demo Page"
                    } else {
                        settings.localTargetUrl.removePrefix("http://")
                    }
                    Text(
                        text = targetSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )

            AssistChip(
                onClick = onEditToken,
                enabled = !locked,
                label = {
                    Text(
                        text = if (tokenInfo != null) {
                            "Token • ${tokenInfo.tunnelId.take(6)}…"
                        } else {
                            "Add CF Token"
                        },
                        maxLines = 1,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.VpnKey,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TunnelConfigSheet(
    settings: TunnelSettings,
    initialFocusToken: Boolean,
    locked: Boolean,
    onDismiss: () -> Unit,
    onSaveToken: (token: String, urlHint: String) -> Unit,
    onClearToken: () -> Unit,
    onSaveQuickOptions: (targetUrl: String, useHelloWorld: Boolean, protocol: TunnelProtocol) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    var selectedTab by rememberSaveable { mutableStateOf(if (initialFocusToken) 1 else 0) }
    val tokenState = rememberTextFieldState(settings.cfToken)
    val tokenInput = tokenState.text.toString()
    var urlHintInput by rememberSaveable { mutableStateOf(settings.permanentUrlHint) }
    var showTokenPlain by rememberSaveable { mutableStateOf(false) }

    var targetInput by rememberSaveable { mutableStateOf(settings.localTargetUrl) }
    var useHelloWorld by rememberSaveable { mutableStateOf(settings.useHelloWorldOrigin) }
    var protocol by rememberSaveable { mutableStateOf(settings.protocol) }

    val parsedTokenResult = remember(tokenInput) {
        if (tokenInput.isBlank()) null else CloudflaredParser.parseTokenInfo(tokenInput)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Tunnel Configuration",
                style = MaterialTheme.typography.headlineSmall,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
            ) {
                ToggleButton(
                    checked = selectedTab == 0,
                    onCheckedChange = { if (it) selectedTab = 0 },
                    modifier = Modifier.weight(1f),
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                ) {
                    Text("Quick & Network")
                }
                ToggleButton(
                    checked = selectedTab == 1,
                    onCheckedChange = { if (it) selectedTab = 1 },
                    modifier = Modifier.weight(1f),
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                ) {
                    Text("CF Token (Permanent)")
                }
            }

            if (selectedTab == 1) {
                Text(
                    text = "Paste a Cloudflare Tunnel token from Zero Trust → Networks → Tunnels to keep a permanent URL instead of a temporary trycloudflare.com subdomain.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedSecureTextField(
                    state = tokenState,
                    enabled = !locked,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Cloudflare Tunnel Token") },
                    placeholder = { Text("eyJhIjoi...") },
                    textObfuscationMode = if (showTokenPlain) {
                        TextObfuscationMode.Visible
                    } else {
                        TextObfuscationMode.Hidden
                    },
                    isError = parsedTokenResult?.isFailure == true,
                    supportingText = {
                        when {
                            parsedTokenResult?.isSuccess == true -> {
                                val info = parsedTokenResult.getOrNull()!!
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = Color(0xFF1E9E5A),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Valid token • Tunnel ${info.tunnelId.take(12)}…")
                                }
                            }

                            parsedTokenResult?.isFailure == true -> {
                                Text(parsedTokenResult.exceptionOrNull()?.message ?: "Invalid token")
                            }

                            else -> {
                                Text("Stored encrypted with Android Keystore")
                            }
                        }
                    },
                    trailingIcon = {
                        Row {
                            IconButton(onClick = { showTokenPlain = !showTokenPlain }) {
                                Icon(
                                    imageVector = if (showTokenPlain) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle visibility",
                                )
                            }
                            IconButton(
                                enabled = !locked,
                                onClick = {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                    if (!clip.isNullOrBlank()) {
                                        tokenState.setTextAndPlaceCursorAtEnd(clip.trim())
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste token")
                            }
                        }
                    },
                )

                OutlinedTextField(
                    value = urlHintInput,
                    onValueChange = { urlHintInput = it },
                    enabled = !locked,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Permanent URL (optional shortcut)") },
                    placeholder = { Text("https://app.yourdomain.com") },
                    singleLine = true,
                    supportingText = {
                        Text("Optional: shown as a quick Copy/Open link when connected.")
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (settings.cfToken.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                tokenState.setTextAndPlaceCursorAtEnd("")
                                urlHintInput = ""
                                onClearToken()
                            },
                            enabled = !locked,
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Remove")
                        }
                    }
                    Button(
                        onClick = { onSaveToken(tokenInput, urlHintInput) },
                        enabled = !locked && parsedTokenResult?.isSuccess == true,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Save & Use Permanent")
                    }
                }
            } else {
                OutlinedTextField(
                    value = targetInput,
                    onValueChange = { targetInput = it },
                    enabled = !locked && !useHelloWorld,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Local Target URL or Port") },
                    placeholder = { Text("http://127.0.0.1:8080") },
                    singleLine = true,
                    supportingText = {
                        Text("Example: http://127.0.0.1:8080 or just 3000")
                    },
                )

                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Built-in Demo Origin",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "Serve Cloudflare's Hello World page for instant testing",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = useHelloWorld,
                            onCheckedChange = { useHelloWorld = it },
                            enabled = !locked,
                        )
                    }
                }

                Text(
                    text = "Edge Transport Protocol",
                    style = MaterialTheme.typography.titleSmall,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                ) {
                    TunnelProtocol.entries.forEachIndexed { index, item ->
                        val shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            TunnelProtocol.entries.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        }
                        ToggleButton(
                            checked = protocol == item,
                            onCheckedChange = { if (it) protocol = item },
                            enabled = !locked,
                            modifier = Modifier.weight(1f),
                            shapes = shapes,
                        ) {
                            Text(item.label)
                        }
                    }
                }

                Button(
                    onClick = { onSaveQuickOptions(targetInput, useHelloWorld, protocol) },
                    enabled = !locked,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save Options")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TunnelLogsSheet(
    logs: List<String>,
    onDismiss: () -> Unit,
    onCopyAll: () -> Unit,
    onClear: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "cloudflared Logs",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = onCopyAll,
                    enabled = logs.isNotEmpty(),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy")
                }
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    onClick = onClear,
                    enabled = logs.isNotEmpty(),
                ) {
                    Text("Clear")
                }
            }

            HorizontalDivider()

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
            ) {
                if (logs.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No logs yet. Start a tunnel to inspect cloudflared output.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(logs) { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

private fun openUrlInBrowser(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}

private fun shareUrl(context: Context, url: String) {
    runCatching {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        context.startActivity(
            Intent.createChooser(sendIntent, "Share Tunnel URL").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}
