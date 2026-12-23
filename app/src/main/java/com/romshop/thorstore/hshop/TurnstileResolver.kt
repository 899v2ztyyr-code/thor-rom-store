package com.romshop.thorstore.hshop

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONTokener

/**
 * Resolves the real download link for an hShop title.
 *
 * hShop gates file downloads behind a Cloudflare Turnstile check, so the
 * app loads the title page in a WebView, waits for the check to complete
 * (usually silently; the user can tap the checkbox if it asks), and reads
 * the resulting "Direct Download" link out of the download widget.
 */
class HsDownloadResolver(
    context: Context,
    titleId: String,
    private val onResult: (Result<HsWidgetLinks>) -> Unit,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeoutTask = Runnable {
        finish(Result.failure(Exception("hShop verification timed out")))
    }
    private var finished = false

    @SuppressLint("SetJavaScriptEnabled")
    val webView: WebView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        setBackgroundColor(0xFF101014.toInt())
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                startPolling()
            }
        }
        loadUrl(HsShopApi.titleUrl(titleId))
        mainHandler.postDelayed(timeoutTask, 150_000)
    }

    private fun startPolling() {
        val js = "(function(){var lb=document.getElementById('landing-box');" +
            "if(lb){var a=lb.querySelector('a[href]');if(a)return lb.outerHTML;}" +
            "return '';})()"
        val poll = object : Runnable {
            override fun run() {
                if (finished || !webView.isAttachedToWindow) {
                    if (!finished) mainHandler.postDelayed(this, 400)
                    return
                }
                webView.evaluateJavascript(js) { raw ->
                    if (finished) return@evaluateJavascript
                    val html = unescapeJs(raw)
                    val links = if (html.isNotEmpty()) HsShopApi.parseWidgetLinks(html) else null
                    if (links != null && (links.direct != null || links.installer != null)) {
                        finish(Result.success(links))
                    } else {
                        mainHandler.postDelayed(this, 500)
                    }
                }
            }
        }
        mainHandler.postDelayed(poll, 600)
    }

    /** evaluateJavascript returns JSON-encoded values; decode them safely. */
    private fun unescapeJs(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return try {
            val v = JSONTokener(raw).nextValue()
            if (v is String) v else ""
        } catch (t: Throwable) {
            ""
        }
    }

    private fun finish(result: Result<HsWidgetLinks>) {
        if (finished) return
        finished = true
        mainHandler.removeCallbacksAndMessages(null)
        onResult(result)
    }

    fun destroy() {
        finished = true
        mainHandler.removeCallbacksAndMessages(null)
        (webView.parent as? android.view.ViewGroup)?.removeView(webView)
        webView.destroy()
    }
}
