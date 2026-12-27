package com.cloudnest.app

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.cloudnest.app.ui.CloudTheme
import com.cloudnest.app.ui.Header
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class BaiduLoginActivity : ComponentActivity() {
    private var browser: WebView? = null
    private var cookies: CookieManager? = null
    private var checking: Job? = null
    private var finishingLogin = false
    private var loading by mutableStateOf(true)
    private var failure by mutableStateOf<String?>(null)
    private var host by mutableStateOf("wappass.baidu.com")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val systemBars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = systemBars, navigationBarStyle = systemBars)
        val view = runCatching { createBrowser() }.getOrElse {
            loading = false
            failure = "无法打开百度登录页，请检查 Android System WebView"
            null
        }
        setContent {
            CloudTheme() {
                Scaffold(
                    topBar = {
                        Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                            Header("百度账号密码登录", back = ::finish, subtitle = host)
                        }
                    },
                ) { insets ->
                    Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        failure?.let { error ->
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                                if (view != null) TextButton(onClick = { view.loadUrl(LOGIN_URL) }) { Text("重试") }
                            }
                        }
                        if (view != null) AndroidView(factory = { view }, modifier = Modifier.fillMaxSize(),
                            onRelease = {
                                if (browser === it) browser = null
                                it.clearCache(true)
                                it.destroy()
                            }, update = {})
                    }
                }
            }
        }
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser(): WebView {
        if (!webViewInitialized) {
            WebView.setDataDirectorySuffix("baidu_login")
            webViewInitialized = true
        }
        val manager = CookieManager.getInstance().also { cookies = it }
        return WebView(this).apply {
            browser = this
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame && !trusted(request.url)

                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    val target = url.toUri()
                    if (!trusted(target)) {
                        view.stopLoading()
                        fail("百度登录页返回了不受支持的地址")
                        return
                    }
                    checking?.cancel()
                    host = target.host.orEmpty()
                    loading = true
                    failure = null
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (url != view.url || finishingLogin) return
                    loading = false
                    val target = url.toUri()
                    if (trusted(target) && target.host == "pan.baidu.com" && failure == null) {
                        awaitSession(manager)
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) fail("无法加载百度登录页，请检查网络")
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame) fail("百度登录页加载失败（HTTP ${response.statusCode}）")
                }
            }
            manager.setAcceptCookie(true)
            manager.removeAllCookies { if (!isFinishing && !isDestroyed) loadUrl(LOGIN_URL) }
        }
    }

    private fun awaitSession(manager: CookieManager) {
        checking?.cancel()
        loading = true
        checking = lifecycleScope.launch {
            repeat(6) { attempt ->
                val session = manager.getCookie(NETDISK_SESSION_URL).orEmpty()
                val names = session.split(';').map(String::trim).filter { it.substringAfter('=', "").isNotBlank() }
                    .map { it.substringBefore('=') }
                if ("BDUSS" in names && ("STOKEN" in names || attempt == 5)) {
                    finishingLogin = true
                    browser?.stopLoading()
                    manager.removeAllCookies {
                        if (!isFinishing && !isDestroyed) {
                            setResult(RESULT_OK, Intent().putExtra(RESULT_SESSION, session))
                            finish()
                        }
                    }
                    return@launch
                }
                delay(500)
            }
            fail("百度网盘尚未建立登录会话，请重试")
        }
    }

    private fun fail(message: String) {
        loading = false
        failure = message
    }

    override fun onDestroy() {
        checking?.cancel()
        browser?.stopLoading()
        if (!finishingLogin) cookies?.removeAllCookies(null)
        super.onDestroy()
    }

    companion object {
        internal const val RESULT_SESSION = "baidu_session"
        private const val LOGIN_URL =
            "https://wappass.baidu.com/passport/login?tpl=netdisk&u=https%3A%2F%2Fpan.baidu.com%2Fdisk%2Fmain"
        private const val NETDISK_SESSION_URL = "https://pan.baidu.com/api/user/getinfo"
        private val loginHosts = setOf("wappass.baidu.com", "passport.baidu.com", "pan.baidu.com", "aq.baidu.com",
            "seccenter.baidu.com", "verify.baidu.com")
        private var webViewInitialized = false

        private fun trusted(uri: Uri): Boolean =
            uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) && uri.host in loginHosts
    }
}
