package com.mrspidy32.flaregate.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.mrspidy32.flaregate.FlareGateApp
import com.mrspidy32.flaregate.MainActivity
import com.mrspidy32.flaregate.tunnel.TunnelForegroundService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityFlowTest {

    private lateinit var fakeNativeDir: File

    private val setupBinaryRule = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<FlareGateApp>()
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            fakeNativeDir = File(app.filesDir, "fake_native_lib_e2e").apply { mkdirs() }
            File(fakeNativeDir, "libcloudflared.so").apply {
                writeText("#!/bin/sh\nsleep 1\n")
                setExecutable(true)
            }
            app.applicationInfo.nativeLibraryDir = fakeNativeDir.absolutePath
        }
    }

    private val activityRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(setupBinaryRule).around(activityRule)

    @Test
    fun `tapping Start Tunnel in MainActivity starts TunnelForegroundService without crashing`() {
        val app = ApplicationProvider.getApplicationContext<FlareGateApp>()
        assertTrue(
            "Expected POST_NOTIFICATIONS granted in test",
            ContextCompat.checkSelfPermission(activityRule.activity, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
        assertTrue("Expected binaryAvailable to be true", app.runtimeController.isBinaryAvailable())

        val startNode = activityRule.onNodeWithText("Start Tunnel").assertExists()
        startNode.assertIsEnabled()
        startNode.performClick()
        activityRule.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        val started = shadowOf(activityRule.activity).nextStartedService
            ?: shadowOf(app).nextStartedService
        assertNotNull(
            "Expected TunnelForegroundService start intent (status=${app.runtimeController.status.value}, logs=${app.runtimeController.logs.value})",
            started,
        )
        assertEquals(TunnelForegroundService::class.java.name, started?.component?.className)
    }
}
