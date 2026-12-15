package com.mrspidy32.flaregate

import android.app.Application
import android.content.Context
import com.mrspidy32.flaregate.data.TunnelPreferencesRepository
import com.mrspidy32.flaregate.system.SystemIntegrationSync
import com.mrspidy32.flaregate.tunnel.TunnelRuntimeController
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class FlareGateApp : Application() {

    lateinit var preferencesRepository: TunnelPreferencesRepository
        private set

    lateinit var runtimeController: TunnelRuntimeController
        private set

    @Volatile
    private var crashRecorderInstalled = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Install before ContentProvider initialization so startup provider crashes are also captured.
        installCrashRecorder()
    }

    override fun onCreate() {
        super.onCreate()
        if (!crashRecorderInstalled) {
            installCrashRecorder()
        }
        preferencesRepository = TunnelPreferencesRepository(this)
        runtimeController = TunnelRuntimeController(this).apply {
            onSystemUiRefresh = { SystemIntegrationSync.refresh(this@FlareGateApp) }
        }
    }

    fun readLastCrashReport(): String? {
        val file = crashReportFile()
        if (!file.exists()) return null
        return runCatching { file.readText().takeIf { it.isNotBlank() } }.getOrNull()
    }

    fun clearLastCrashReport() {
        runCatching { crashReportFile().delete() }
    }

    private fun crashReportFile(): File = File(filesDir, CRASH_LOG_FILE)

    private fun installCrashRecorder() {
        if (crashRecorderInstalled) return
        crashRecorderInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                PrintWriter(sw).use { pw ->
                    pw.println("Thread: ${thread.name}")
                    throwable.printStackTrace(pw)
                }
                filesDir.mkdirs()
                crashReportFile().writeText(sw.toString().take(8192))
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        private const val CRASH_LOG_FILE = "last_crash.txt"
    }
}
