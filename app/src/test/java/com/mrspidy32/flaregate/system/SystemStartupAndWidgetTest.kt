package com.mrspidy32.flaregate.system

import androidx.glance.GlanceId
import androidx.glance.action.actionParametersOf
import androidx.startup.InitializationProvider
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import com.mrspidy32.flaregate.FlareGateApp
import com.mrspidy32.flaregate.MainActivity
import com.mrspidy32.flaregate.tunnel.TunnelForegroundService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SystemStartupAndWidgetTest {

    @Test
    fun `WorkManager and reflective Android entrypoints initialize cleanly on SDK 35`() {
        val app = ApplicationProvider.getApplicationContext<FlareGateApp>()
        Robolectric.setupContentProvider(InitializationProvider::class.java)

        val workManager = WorkManager.getInstance(app)
        assertNotNull("Expected WorkManager to initialize cleanly on SDK 35", workManager)

        // Verify zero-argument reflection succeeds for manifest/Glance entrypoints.
        assertNotNull(FlareGateApp::class.java.getDeclaredConstructor().newInstance())
        assertNotNull(MainActivity::class.java.getDeclaredConstructor().newInstance())
        assertNotNull(TunnelForegroundService::class.java.getDeclaredConstructor().newInstance())
        assertNotNull(TunnelTileService::class.java.getDeclaredConstructor().newInstance())
        assertNotNull(FlareGateWidgetReceiver::class.java.getDeclaredConstructor().newInstance())
        assertNotNull(ToggleTunnelWidgetAction::class.java.getDeclaredConstructor().newInstance())
    }

    @Test
    fun `ToggleTunnelWidgetAction starts service cleanly without crashing`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<FlareGateApp>()
        val fakeNativeDir = File(app.filesDir, "fake_native_widget").apply { mkdirs() }
        File(fakeNativeDir, "libcloudflared.so").apply {
            writeText("#!/bin/sh\nsleep 1\n")
            setExecutable(true)
        }
        app.applicationInfo.nativeLibraryDir = fakeNativeDir.absolutePath

        val action = ToggleTunnelWidgetAction::class.java.getDeclaredConstructor().newInstance()
        val glanceId = object : GlanceId {}
        action.onAction(app, glanceId, actionParametersOf())

        val started = shadowOf(app).nextStartedService
        assertNotNull("Expected widget toggle to request TunnelForegroundService", started)
        assertEquals(TunnelForegroundService::class.java.name, started?.component?.className)
        assertTrue(app.runtimeController.isBinaryAvailable())
    }
}
