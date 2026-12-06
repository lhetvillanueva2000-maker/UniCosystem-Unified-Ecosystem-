package com.unicosystem.app.feature.gestures

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Ui

/**
 * Hosts the bundled gesture pages. They are served from the APK through a virtual https origin
 * (a secure context, which the camera API requires), so everything works fully offline.
 */
object AirWeb {
    const val HOST = "uni.local"

    fun url(page: String, query: String = ""): String = "https://$HOST/air/$page" + if (query.isEmpty()) "" else "?$query"

    @SuppressLint("SetJavaScriptEnabled")
    fun setup(ctx: Context, wv: WebView, bridge: AirBridge) {
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.cacheMode = WebSettings.LOAD_NO_CACHE
        s.setSupportMultipleWindows(false)
        wv.setBackgroundColor(0)
        wv.addJavascriptInterface(bridge, "UniNative")
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host != HOST) return WebResourceResponse("text/plain", "utf-8", 404, "Blocked", emptyMap(), null)
                val path = u.path?.removePrefix("/") ?: return null
                return try {
                    val stream = ctx.assets.open(path)
                    WebResourceResponse(mime(path), if (isText(path)) "utf-8" else null, 200, "OK", mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"), stream)
                } catch (t: Throwable) {
                    Diag.log("airweb", "missing asset $path")
                    WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), null)
                }
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                Ui.post {
                    if (Perms.camera(ctx)) request.grant(request.resources) else request.deny()
                }
            }
        }
    }

    private fun isText(p: String) = p.endsWith(".html") || p.endsWith(".js") || p.endsWith(".css")

    private fun mime(p: String): String = when {
        p.endsWith(".html") -> "text/html"
        p.endsWith(".js") -> "application/javascript"
        p.endsWith(".css") -> "text/css"
        p.endsWith(".wasm") -> "application/wasm"
        p.endsWith(".png") -> "image/png"
        else -> "application/octet-stream"
    }
}

/** Receives events from the gesture pages. Methods run on a WebView thread, so listeners must post. */
class AirBridge(
    private val gestureCb: (String) -> Unit = {},
    private val statusCb: (String) -> Unit = {},
    private val shareGestureCb: (String) -> Unit = {},
    private val shareStatusCb: (String) -> Unit = {}
) {
    @android.webkit.JavascriptInterface
    fun onGesture(type: String) { gestureCb(type) }

    @android.webkit.JavascriptInterface
    fun onStatus(s: String) { statusCb(s) }

    @android.webkit.JavascriptInterface
    fun onShareGesture(s: String) { shareGestureCb(s) }

    @android.webkit.JavascriptInterface
    fun onShareStatus(s: String) { shareStatusCb(s) }
}
