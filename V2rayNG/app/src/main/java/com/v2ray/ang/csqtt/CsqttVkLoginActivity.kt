package com.v2ray.ang.csqtt

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.util.LogUtil

/**
 * In-app VK login that turns the browser session into the profile's VK session string.
 *
 * VK hands out a session only to its own JavaScript login page, and `remixsid` is HttpOnly, so
 * a session cannot be produced by exporting cookies from another browser without copying a
 * file around. This WebView is its own cookie jar: once the user is logged in, the cookies are
 * read here and returned to the profile editor, and no secret leaves the app.
 *
 * Result: `RESULT_OK` with [EXTRA_SESSION] as `name=value; …`, or `RESULT_CANCELED` when the
 * user backs out or leaves the page without finishing the login.
 */
class CsqttVkLoginActivity : ComponentActivity() {

    private var loginWebView: WebView? = null
    private var resultHandled = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().setAcceptCookie(true)
        installBackHandler()

        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.csqtt_vk_login_title),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = 8.dp)
                        )
                        TextButton(onClick = { cancel() }) {
                            Text(stringResource(R.string.csqtt_vk_login_cancel))
                        }
                    }
                    Text(
                        text = stringResource(R.string.csqtt_vk_login_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        var isLoading by rememberSaveable { mutableStateOf(true) }
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    loginWebView = this
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        databaseEnabled = true
                                        mediaPlaybackRequiresUserGesture = false
                                        loadWithOverviewMode = true
                                        useWideViewPort = true
                                        allowFileAccess = false
                                        allowContentAccess = false
                                        cacheMode = WebSettings.LOAD_DEFAULT
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            isLoading = false
                                            captureSession(view)
                                        }
                                    }
                                    webChromeClient = WebChromeClient()
                                    loadUrl(LOGIN_URL)
                                }
                            }
                        )
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.Center).size(48.dp),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }

    /** Reads the cookie jars VK uses and finishes once the login produced a usable session. */
    private fun captureSession(view: WebView?) {
        if (view == null || resultHandled || isFinishing) return
        val manager = CookieManager.getInstance()
        val headers = COOKIE_URLS.map { url -> runCatching { manager.getCookie(url) }.getOrNull() }
        val session = CsqttVkSession.mergeBrowserCookies(headers) ?: return
        resultHandled = true
        runCatching { manager.flush() }
        LogUtil.i(AppConfig.TAG, "CSQTT: VK login session captured")
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SESSION, session))
        finish()
    }

    private fun cancel() {
        if (resultHandled) return
        resultHandled = true
        setResult(RESULT_CANCELED)
        finish()
    }

    /** Walks back through VK's own pages; leaving the first page cancels the login. */
    private fun installBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val webView = loginWebView
                if (webView != null && webView.canGoBack()) webView.goBack() else cancel()
            }
        })
    }

    override fun onDestroy() {
        loginWebView?.let { webView ->
            runCatching {
                webView.stopLoading()
                webView.webViewClient = WebViewClient()
                webView.webChromeClient = null
                webView.loadUrl("about:blank")
                webView.removeAllViews()
                webView.destroy()
            }
        }
        loginWebView = null
        super.onDestroy()
    }

    companion object {
        /** Result extra: the `name=value; …` cookie set of the logged-in VK session. */
        const val EXTRA_SESSION = "csqtt_vk_session"

        /** VK's own login entry point; the page decides between the web form and VK ID. */
        private const val LOGIN_URL = "https://vk.com/login"

        /**
         * Origins whose cookie jars hold the session cookies of the login page. The login
         * hosts matter as much as the site ones: VK keeps `p`, `sua` and `sui` on
         * `.login.vk.ru` / `.login.vk.com`, and the web-token exchange refuses a cookie set
         * without them. `m.vk.ru` is where the mobile login lands, `vk.com` where the desktop
         * one starts.
         */
        private val COOKIE_URLS = listOf(
            "https://vk.com",
            "https://m.vk.com",
            "https://login.vk.com",
            "https://vk.ru",
            "https://m.vk.ru",
            "https://login.vk.ru",
            "https://api.vk.ru"
        )
    }
}
