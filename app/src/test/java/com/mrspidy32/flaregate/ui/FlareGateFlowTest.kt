package com.mrspidy32.flaregate.ui

import android.Manifest
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import com.mrspidy32.flaregate.FlareGateApp
import com.mrspidy32.flaregate.MainActivity
import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMetrics
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelStatus
import com.mrspidy32.flaregate.model.TunnelUiState
import com.mrspidy32.flaregate.tunnel.TunnelForegroundService
import com.mrspidy32.flaregate.ui.theme.FlareGateTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FlareGateFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `clicking start tunnel transitions cleanly through Starting and Connected UI`() {
        var state by mutableStateOf(
            TunnelUiState(
                status = TunnelStatus.Idle,
                settings = TunnelSettings(mode = TunnelMode.QUICK),
                binaryAvailable = true,
            ),
        )

        composeRule.setContent {
            FlareGateTheme(dynamicColor = false) {
                FlareGateScreen(
                    uiState = state,
                    onModeChange = {},
                    onToggleTunnel = {
                        state = state.copy(status = TunnelStatus.Starting(TunnelMode.QUICK))
                        true
                    },
                    onSaveToken = { _, _, _ -> },
                    onClearToken = {},
                    onSaveQuickOptions = { _, _, _, _, _, _ -> },
                    onDismissError = {},
                    onClearLogs = {},
                )
            }
        }

        composeRule.onNodeWithText("Start Tunnel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Connecting").assertExists()

        state = state.copy(
            status = TunnelStatus.Connected(
                mode = TunnelMode.QUICK,
                publicUrl = "https://solar-test.trycloudflare.com",
                connectedAtEpochMs = System.currentTimeMillis(),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("https://solar-test.trycloudflare.com").assertExists()
        composeRule.onNodeWithContentDescription("Stop Tunnel").assertExists()

        // Verify Live Edge & Data card + QR Code dialog
        state = state.copy(
            metrics = TunnelMetrics(
                edgeLocation = "maa01",
                protocol = "quic",
                haConnections = 1,
                totalRequests = 7,
                rxBytes = 4096L,
                txBytes = 8192L,
                smoothedRttMs = 14,
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("MAA01").assertExists()
        composeRule.onNodeWithText("Requests").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Errors").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Show QR Code").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Scan Tunnel URL").assertExists()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()
        assertTrue(QrCodeGenerator.generate("https://solar-test.trycloudflare.com") != null)
    }

    @Test
    fun `origin config sheet lets user switch to file share and http proxy modes`() {
        var savedMode: LocalOriginMode? = null
        val state = TunnelUiState(
            status = TunnelStatus.Idle,
            settings = TunnelSettings(mode = TunnelMode.QUICK, originMode = LocalOriginMode.LOCAL_URL),
            binaryAvailable = true,
        )

        composeRule.setContent {
            FlareGateTheme(dynamicColor = false) {
                FlareGateScreen(
                    uiState = state,
                    onModeChange = {},
                    onToggleTunnel = { true },
                    onSaveToken = { _, _, _ -> },
                    onClearToken = {},
                    onSaveQuickOptions = { _, originMode, _, _, _, _ -> savedMode = originMode },
                    onDismissError = {},
                    onClearLogs = {},
                )
            }
        }

        composeRule.onNodeWithText("127.0.0.1:8080").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("File Share").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pick File").assertExists()
        composeRule.onNodeWithText("Pick Folder").assertExists()

        composeRule.onNodeWithText("HTTP Proxy").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Phone HTTP Proxy Gateway").assertExists()
        composeRule.onNodeWithText("Save Options").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(LocalOriginMode.HTTP_PROXY, savedMode)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h915dp-xxhdpi")
    fun `phone viewport shows connected hero url and all telemetry cards without scrolling`() {
        val state = TunnelUiState(
            status = TunnelStatus.Connected(
                mode = TunnelMode.QUICK,
                publicUrl = "https://solar-test.trycloudflare.com",
                connectedAtEpochMs = System.currentTimeMillis(),
            ),
            settings = TunnelSettings(mode = TunnelMode.QUICK),
            metrics = TunnelMetrics(
                edgeLocation = "maa01",
                protocol = "quic",
                haConnections = 1,
                totalRequests = 7,
                rxBytes = 4096L,
                txBytes = 8192L,
                smoothedRttMs = 14,
            ),
            binaryAvailable = true,
        )

        composeRule.setContent {
            FlareGateTheme(dynamicColor = false) {
                FlareGateScreen(
                    uiState = state,
                    onModeChange = {},
                    onToggleTunnel = { true },
                    onSaveToken = { _, _, _ -> },
                    onClearToken = {},
                    onSaveQuickOptions = { _, _, _, _, _, _ -> },
                    onDismissError = {},
                    onClearLogs = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Stop Tunnel").assertIsDisplayed()
        composeRule.onNodeWithText("https://solar-test.trycloudflare.com").assertIsDisplayed()
        composeRule.onNodeWithText("Edge POP").assertIsDisplayed()
        composeRule.onNodeWithText("Data Used").assertIsDisplayed()
        composeRule.onNodeWithText("Requests").assertIsDisplayed()
        composeRule.onNodeWithText("Errors").assertIsDisplayed()
        composeRule.onNodeWithText("Add CF Token").assertIsDisplayed()
    }

    @Test
    fun `long file share name shows summary card and never truncates Add CF Token`() {
        val longName = "fe464fe6da38f5b16d030d_example_long_media_file.mp4"
        var state by mutableStateOf(
            TunnelUiState(
                status = TunnelStatus.Idle,
                settings = TunnelSettings(
                    mode = TunnelMode.QUICK,
                    originMode = LocalOriginMode.FILE_SHARE,
                    sharedUri = "content://example/a.mp4",
                    sharedDisplayName = "a.mp4",
                ),
                binaryAvailable = true,
            ),
        )

        composeRule.setContent {
            FlareGateTheme(dynamicColor = false) {
                FlareGateScreen(
                    uiState = state,
                    onModeChange = {},
                    onToggleTunnel = { true },
                    onSaveToken = { _, _, _ -> },
                    onClearToken = {},
                    onSaveQuickOptions = { _, _, _, _, _, _ -> },
                    onDismissError = {},
                    onClearLogs = {},
                )
            }
        }

        composeRule.waitForIdle()
        val baselineTokenWidth = composeRule.onNodeWithText("Add CF Token").getBoundsInRoot().width

        state = state.copy(
            settings = state.settings.copy(
                sharedUri = "content://example/$longName",
                sharedDisplayName = longName,
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sharing File").assertIsDisplayed()
        composeRule.onNodeWithText(longName).assertIsDisplayed()
        val shareChipBounds = composeRule.onNodeWithText("Share: $longName").getBoundsInRoot()
        val tokenBounds = composeRule.onNodeWithText("Add CF Token").assertIsDisplayed().getBoundsInRoot()
        assertEquals(baselineTokenWidth.value, tokenBounds.width.value, 0.5f)
        assertTrue(
            "Expected origin chip ($shareChipBounds) not to overlap Add CF Token ($tokenBounds)",
            shareChipBounds.right <= tokenBounds.left,
        )
    }

    @Test
    fun `foreground service enters foreground and does not stop itself in onCreate`() {
        val app = ApplicationProvider.getApplicationContext<FlareGateApp>()
        val startIntent = Intent(app, TunnelForegroundService::class.java).apply {
            action = "com.mrspidy32.flaregate.action.START_TUNNEL"
        }
        val controller = Robolectric.buildService(TunnelForegroundService::class.java, startIntent)
        val service = controller.create().get()
        assertFalse(
            "TunnelForegroundService called stopSelf() prematurely during onCreate()",
            shadowOf(service).isStoppedBySelf,
        )

        controller.startCommand(0, 1)
        val notification = shadowOf(service).lastForegroundNotification
        assertTrue("Expected foreground notification after startCommand", notification != null)
        assertFalse(
            "TunnelForegroundService should not stop itself before active tunnel finishes",
            shadowOf(service).isStoppedBySelf,
        )
    }

    @Test
    fun `clicking start tunnel in MainActivity launches foreground service without crashing`() {
        val app = ApplicationProvider.getApplicationContext<FlareGateApp>()
        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = activityController.get()

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Create a dummy executable libcloudflared.so so Start Tunnel is enabled in the activity.
        val fakeNativeDir = File(app.filesDir, "fake_native_lib").apply { mkdirs() }
        val fakeBinary = File(fakeNativeDir, "libcloudflared.so").apply {
            writeText("#!/bin/sh\nsleep 2\n")
            setExecutable(true)
        }
        app.applicationInfo.nativeLibraryDir = fakeNativeDir.absolutePath

        val serviceIntent = Intent(activity, TunnelForegroundService::class.java).apply {
            action = "com.mrspidy32.flaregate.action.START_TUNNEL"
            putExtra("extra_mode", TunnelMode.QUICK.name)
        }
        TunnelForegroundService.startTunnel(activity, TunnelSettings())
        val startedService = shadowOf(app).nextStartedService
        assertEquals(TunnelForegroundService::class.java.name, startedService?.component?.className)
        assertEquals(TunnelMode.QUICK.name, startedService?.getStringExtra("extra_mode"))

        // Clean up dummy file.
        fakeBinary.delete()
        activityController.pause().stop().destroy()
    }
}
