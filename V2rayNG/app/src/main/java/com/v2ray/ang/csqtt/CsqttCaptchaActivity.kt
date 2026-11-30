package com.v2ray.ang.csqtt

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil

/**
 * Manual captcha WebView (ported from csqtt ManlCaptchaActivity). The user solves the VK
 * slider/checkbox challenge; the intercepted success_token is delivered to
 * [CsqttManualCaptcha], which returns it to the csqtt client. Dismissing the VK dialog
 * stops the tunnel via [CsqttManualCaptcha.onCancelAndStop].
 */
class CsqttCaptchaActivity : ComponentActivity() {
    private var captchaWebView: WebView? = null

    private val interceptorJSCode = """
        (function() {
            if (window.__csqtt_interceptor_installed) return;
            window.__csqtt_interceptor_installed = true;
            const origFetch = window.fetch;
            window.fetch = async function() {
                const args = arguments;
                const url = args[0] || '';
                if (typeof url === 'string' && url.includes('captchaNotRobot.check')) {
                    const response = await origFetch.apply(this, args);
                    const clone = response.clone();
                    try {
                        const data = await clone.json();
                        if (data.response && data.response.success_token) {
                            window.CsqttCaptcha.onSuccess(data.response.success_token);
                        } else if (data.error) {
                            window.CsqttCaptcha.onError(JSON.stringify(data.error));
                        }
                    } catch(e) {}
                    return response;
                }
                return origFetch.apply(this, args);
            };
            const origXHROpen = XMLHttpRequest.prototype.open;
            const origXHRSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(method, url) {
                this._csqtt_url = url;
                return origXHROpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function() {
                const xhr = this;
                if (xhr._csqtt_url && xhr._csqtt_url.includes('captchaNotRobot.check')) {
                    xhr.addEventListener('load', function() {
                        try {
                            const data = JSON.parse(xhr.responseText);
                            if (data.response && data.response.success_token) {
                                window.CsqttCaptcha.onSuccess(data.response.success_token);
                            } else if (data.error) {
                                window.CsqttCaptcha.onError(JSON.stringify(data.error));
                            }
                        } catch(e) {}
                    });
                }
                return origXHRSend.apply(this, arguments);
            };
        })();
    """.trimIndent()

    private val hideElementsJSCode = """
        (function() {
            document.addEventListener('click', function(e) {
                if (e.target.closest('.vkc__ModalCardBase-module__dismiss')) {
                    window.CsqttCaptcha.onCancelAndStop();
                }
            });
            const style = document.createElement('style');
            style.innerHTML = `
                .vkc__VisuallyHiddenModalOverlay-module__host,
                .vkc__ModalOverlay-module__host,
                .vkc__KaleidoscopeScreen-module__logoBlock,
                .vkc__KaleidoscopeScreen-module__captchaId,
                .vkc__SliderCaptcha-module__descriptionLink,
                .vkc__SliderCaptcha-module__changeTypeButton { display: none !important; }
                body, html, .vkc__ModalCard-module__host, .vkc__AppRoot-module__host, .vkui__root {
                    background: transparent !important; box-shadow: none !important;
                }
                .vkc__ModalCardBase-module__container { background: #000000 !important; box-shadow: none !important; }
                .vkc__ModalCardBase-module__dismiss { color: #ef4444 !important; transform: scale(0.8) translateX(-12px) !important; }
                .vkc__ModalCardBase-module__dismiss svg { fill: #ef4444 !important; }
                .vkc__RefreshButton-module__text, .vkc__SliderCaptcha-module__description { color: #ffffff !important; }
                .vkc__SwipeButton-module__track { background-color: #ffffff !important; }
                .vkc__SwipeButton-module__track span { color: #0000FF !important; }
            `;
            document.head.appendChild(style);
        })();
    """.trimIndent()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CsqttManualCaptcha.activeActivity = this
        val redirectUri = intent.getStringExtra("redirectUri") ?: return finish()
        if (!CsqttCaptchaUriPolicy.isAllowed(redirectUri)) {
            CsqttManualCaptcha.notifyResult(Result.failure(IllegalArgumentException("Captcha URI not allowed")))
            return finish()
        }

        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    var isLoading by rememberSaveable { mutableStateOf(true) }
                    Surface(modifier = Modifier.fillMaxSize(), color = Color.Transparent, tonalElevation = 0.dp, shadowElevation = 0.dp) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    captchaWebView = this
                                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        mediaPlaybackRequiresUserGesture = false
                                        loadWithOverviewMode = true
                                        useWideViewPort = true
                                        blockNetworkLoads = false
                                        allowFileAccess = false
                                        allowContentAccess = false
                                        cacheMode = WebSettings.LOAD_DEFAULT
                                    }
                                    addJavascriptInterface(object {
                                        @JavascriptInterface
                                        fun onSuccess(token: String) {
                                            CsqttManualCaptcha.notifyResult(Result.success(token))
                                            finish()
                                        }

                                        @JavascriptInterface
                                        fun onError(err: String) {
                                            CsqttManualCaptcha.notifyResult(Result.failure(Exception("VK Captcha error: $err")))
                                            finish()
                                        }

                                        @JavascriptInterface
                                        fun onCancelAndStop() {
                                            CsqttManualCaptcha.onCancelAndStop?.invoke()
                                            CsqttManualCaptcha.notifyResult(Result.failure(Exception("Cancelled and stopped by user")))
                                            finish()
                                        }
                                    }, "CsqttCaptcha")
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                            !CsqttCaptchaUriPolicy.isAllowed(request.url.toString())

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                            super.onPageStarted(view, url, favicon)
                                            view?.evaluateJavascript(interceptorJSCode, null)
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            view?.evaluateJavascript(interceptorJSCode, null)
                                            view?.evaluateJavascript(hideElementsJSCode, null)
                                            isLoading = false
                                        }
                                    }
                                    webChromeClient = WebChromeClient()
                                    loadUrl(redirectUri)
                                }
                            }
                        )
                    }
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center).size(48.dp), color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        captchaWebView?.let { webView ->
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface("CsqttCaptcha")
                webView.webViewClient = WebViewClient()
                webView.webChromeClient = null
                webView.loadUrl("about:blank")
                webView.removeAllViews()
                webView.destroy()
            }
        }
        captchaWebView = null
        super.onDestroy()
        if (CsqttManualCaptcha.activeActivity === this) {
            CsqttManualCaptcha.activeActivity = null
        }
    }
}