package com.cloudnest.app.player

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import androidx.core.content.edit
import androidx.annotation.RequiresApi
import com.cloudnest.app.BuildConfig
import java.io.File

internal class PlaybackDiagnostics private constructor(private val preferences: SharedPreferences, private val report: File) {
    private data class Attempt(val pid: Int, val started: Long, val stage: String, val version: String)

    @Volatile private var stage = "打开播放器"

    fun mark(value: String) {
        if (active !== this || stage == value) return
        stage = value
        preferences.edit { putString("stage", value) }
    }

    fun finish() {
        if (active !== this) return
        active = null
        preferences.edit { clear() }
    }

    private fun record(error: Throwable) {
        val text = buildString {
            appendLine(header(stage, BuildConfig.VERSION_NAME))
            for (cause in generateSequence(error) { it.cause }.take(4)) {
                appendLine(cause.javaClass.name)
                cause.stackTrace.take(24).forEach { frame -> appendLine("  at $frame") }
            }
        }
        report.writeText(text)
    }

    companion object {
        @Volatile private var active: PlaybackDiagnostics? = null
        private var handlerInstalled = false

        @Synchronized
        fun start(context: Context): PlaybackDiagnostics? {
            if (!BuildConfig.DEBUG) return null
            val app = context.applicationContext
            if (!handlerInstalled) {
                val previous = Thread.getDefaultUncaughtExceptionHandler()
                if (previous != null) {
                    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                        try {
                            active?.record(error)
                        } catch (_: Exception) {
                            // Diagnostics must not prevent Android from handling the original crash.
                        } finally {
                            previous.uncaughtException(thread, error)
                        }
                    }
                    handlerInstalled = true
                }
            }
            return PlaybackDiagnostics(prefs(app), reportFile(app)).also { session ->
                active = session
                session.preferences.edit {
                    putInt("pid", Process.myPid())
                    putLong("started", System.currentTimeMillis())
                    putString("stage", session.stage)
                    putString("version", BuildConfig.VERSION_NAME)
                }
            }
        }

        fun lastReport(context: Context): String? {
            if (!BuildConfig.DEBUG) return null
            val file = reportFile(context)
            val recorded = runCatching { file.takeIf(File::isFile)?.readText() }.getOrNull()
            val attempt = synchronized(this) {
                val preferences = prefs(context)
                val pid = preferences.getInt("pid", 0)
                if (pid == 0 || pid == Process.myPid()) return recorded
                Attempt(pid, preferences.getLong("started", 0), preferences.getString("stage", null).orEmpty(),
                    preferences.getString("version", BuildConfig.VERSION_NAME).orEmpty())
                    .also { preferences.edit { clear() } }
            }
            val systemReport = if (recorded == null && Build.VERSION.SDK_INT >= 30) {
                runCatching { systemExitReport(context, attempt) }.getOrNull()
            } else null
            if (systemReport != null) try {
                file.writeText(systemReport)
            } catch (_: java.io.IOException) {
                // The in-memory report is still available.
            }
            return recorded ?: systemReport
        }

        fun dismiss(context: Context) {
            reportFile(context).delete()
        }

        @RequiresApi(30)
        private fun systemExitReport(context: Context, attempt: Attempt): String? {
            val manager = context.getSystemService(ActivityManager::class.java)
            val exit = manager.getHistoricalProcessExitReasons(context.packageName, attempt.pid, 1)
                .firstOrNull { it.timestamp >= attempt.started } ?: return null
            val reason = when (exit.reason) {
                ApplicationExitInfo.REASON_CRASH -> "应用异常退出"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "原生代码异常退出"
                ApplicationExitInfo.REASON_ANR -> "应用无响应"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "系统因内存不足结束应用"
                else -> return null
            }
            return "${header(attempt.stage, attempt.version)}\n系统记录 $reason（${exit.reason}，状态 ${exit.status}）"
        }

        private fun header(stage: String, version: String) = "云栖 $version · Android ${Build.VERSION.SDK_INT} · $stage"
        private fun prefs(context: Context) = context.getSharedPreferences("playback_diagnostic_attempt", Context.MODE_PRIVATE)
        private fun reportFile(context: Context) = File(context.noBackupFilesDir, "playback-diagnostic.txt")
    }
}
