package com.cloudnest.app

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.content.edit
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.cloudnest.app.data.ShareLink
import com.cloudnest.app.player.PlaybackDiagnostics
import com.cloudnest.app.ui.CloudNest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val model: CloudModel by viewModels()
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val passwordLogin = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.getStringExtra(BaiduLoginActivity.RESULT_SESSION)?.let(model::acceptPasswordSession)
        }
    }
    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }
    private val clipboardChanged = ClipboardManager.OnPrimaryClipChangedListener { checkClipboard() }

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.localize(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            val dark = when (model.appearance) {
                Appearance.Automatic -> isSystemInDarkTheme()
                Appearance.Light -> false
                Appearance.Dark -> true
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            CloudNest(model, dark, AppLanguage.current(this), { AppLanguage.change(this, it) }, launchPasswordLogin = {
                passwordLogin.launch(Intent(this, BaiduLoginActivity::class.java))
            }, share = { text ->
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text), "分享百度网盘链接"))
            }, requestNotifications = { requestAppNotifications(notifications) }, protectLogin = { enabled ->
                if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            })
        }
        if (BuildConfig.DEBUG) showPlaybackDiagnostics()
    }

    private fun showPlaybackDiagnostics() {
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) { PlaybackDiagnostics.lastReport(this@MainActivity) }
                ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            AlertDialog.Builder(this@MainActivity)
                .setTitle("上次播放异常退出")
                .setMessage("可以复制诊断信息，帮助定位这次退出。")
                .setPositiveButton("复制诊断信息") { _, _ ->
                    clipboard.setPrimaryClip(ClipData.newPlainText("云栖播放诊断", report))
                    PlaybackDiagnostics.dismiss(this@MainActivity)
                }
                .setNegativeButton("关闭") { _, _ -> PlaybackDiagnostics.dismiss(this@MainActivity) }
                .show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    override fun onStart() {
        super.onStart()
        clipboard.addPrimaryClipChangedListener(clipboardChanged)
    }

    override fun onStop() {
        clipboard.removePrimaryClipChangedListener(clipboardChanged)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) checkClipboard()
    }

    private fun checkClipboard() {
        if (!hasWindowFocus()) return
        val link = runCatching {
            val description = clipboard.primaryClipDescription ?: return
            if (!description.hasMimeType("text/*")) return
            val clip = clipboard.primaryClip ?: return
            (0 until clip.itemCount).firstNotNullOfOrNull { i ->
                val item = clip.getItemAt(i)
                val text = item.text ?: item.uri?.toString()
                text?.take(16_000)?.toString()?.let(ShareLink::parse)
            }
        }.getOrNull()
        if (link != null) model.offerClipboardShare(link)
    }

    private fun receive(intent: Intent) {
        if (intent.getBooleanExtra("transfers", false)) model.tab = 1
        val raw = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            else -> null
        } ?: return
        val link = ShareLink.parse(raw)
        if (link == null) model.showError("未找到有效的百度网盘分享链接")
        else model.openShare(link)
    }
}

internal fun ComponentActivity.requestAppNotifications(launcher: ActivityResultLauncher<String>) {
    if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED) return
    val preferences = getSharedPreferences(MainActivity::class.java.simpleName, Context.MODE_PRIVATE)
    if (preferences.getBoolean("notifications_requested", false)) return
    preferences.edit { putBoolean("notifications_requested", true) }
    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
}
