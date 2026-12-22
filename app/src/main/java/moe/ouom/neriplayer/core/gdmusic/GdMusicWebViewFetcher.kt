package moe.ouom.neriplayer.core.gdmusic

import android.annotation.SuppressLint
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.ouom.neriplayer.common.logging.NPLogger
import moe.ouom.neriplayer.network.weblogin.WebViewNetworkRoute
import moe.ouom.neriplayer.platform.gdmusic.GdMusicWebFetchResult
import moe.ouom.neriplayer.platform.gdmusic.GdMusicWebFetcher

private sealed interface HiddenFetchOutcome {
    data class Response(val result: GdMusicWebFetchResult) : HiddenFetchOutcome
    data object Challenge : HiddenFetchOutcome
}

private class HiddenPageState {
    var started: Boolean = false
    var finished: Boolean = false
    var httpErrorStatus: Int? = null
    var mainFrameError: Boolean = false
    var rendererGone: Boolean = false
}

/**
 * Performs GD Music web requests inside the app's native Android WebView.
 *
 * The WebView normally stays hidden. If Cloudflare shows a challenge it hands
 * the request to [GdMusicWebChallengeActivity]; cookies stay in the app's
 * WebView CookieManager, so a successful clearance is reused on later songs
 * and on later launches without showing the page again.
 */
internal class GdMusicWebViewFetcher(
    private val applicationContext: Application
) : GdMusicWebFetcher {
    companion object {
        private const val TAG = "NERI-GdMusicWebView"
        private const val HIDDEN_FETCH_TIMEOUT_MS = 30_000L
        private const val CHALLENGE_GRACE_MS = 1_500L
        private const val POLL_INTERVAL_MS = 350L
        private const val JS_EVAL_TIMEOUT_MS = 2_000L
    }

    private val requestLock = Mutex()

    override suspend fun fetch(url: String): GdMusicWebFetchResult? = requestLock.withLock {
        withContext(Dispatchers.Main.immediate) {
            // WebView does not see OkHttp's custom proxy selector. Apply the
            // app's current route before letting the browser make the request.
            WebViewNetworkRoute.awaitCurrent(applicationContext)

            when (val outcome = fetchHidden(url)) {
                is HiddenFetchOutcome.Response -> outcome.result
                HiddenFetchOutcome.Challenge -> {
                    NPLogger.i(TAG, "Cloudflare拦截网页请求，打开WebView验证 host=${Uri.parse(url).host.orEmpty()}")
                    GdMusicWebChallengeCoordinator.fetch(applicationContext, url)
                }
                null -> null
            }
        }
    }

    private suspend fun fetchHidden(url: String): HiddenFetchOutcome? =
        withContext(Dispatchers.Main.immediate) {
            val state = HiddenPageState()
            var view: WebView? = null
            try {
                view = createHiddenWebView(state)
                loadHidden(view, state, url)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                NPLogger.w(TAG, "隐藏WebView请求失败：${t.message}", t)
                null
            } finally {
                view?.let(::destroyWebView)
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createHiddenWebView(state: HiddenPageState): WebView =
        WebView(applicationContext).also { view ->
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadsImagesAutomatically = false
                allowFileAccess = false
                allowContentAccess = false
                javaScriptCanOpenWindowsAutomatically = false
                mediaPlaybackRequiresUserGesture = true
            }
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(view, true)
            }
            view.webChromeClient = WebChromeClient()
            view.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    state.started = true
                    state.finished = false
                    state.httpErrorStatus = null
                    state.mainFrameError = false
                    super.onPageStarted(view, url, favicon)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    state.finished = true
                    super.onPageFinished(view, url)
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true) {
                        state.httpErrorStatus = errorResponse?.statusCode
                    }
                    super.onReceivedHttpError(view, request, errorResponse)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        state.mainFrameError = true
                    }
                    super.onReceivedError(view, request, error)
                }

                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail
                ): Boolean {
                    state.rendererGone = true
                    return true
                }
            }
        }

    private suspend fun loadHidden(
        view: WebView,
        state: HiddenPageState,
        url: String
    ): HiddenFetchOutcome? {
        val deadline = SystemClock.elapsedRealtime() + HIDDEN_FETCH_TIMEOUT_MS
        var challengeSinceMs = 0L
        view.loadUrl(url, gdMusicWebViewRequestHeaders(url))

        while (SystemClock.elapsedRealtime() < deadline) {
            if (state.rendererGone) return null
            if (state.mainFrameError) return null

            if (state.started) {
                val probe = readProbe(view)
                if (probe != null) {
                    val decision = GdMusicWebPageProbeReader.decide(
                        probe = probe,
                        httpErrorStatus = state.httpErrorStatus,
                        pageFinished = state.finished
                    )
                    when (decision.kind) {
                        GdMusicWebPageDecisionKind.RESPONSE -> {
                            val result = decision.result ?: continue
                            CookieManager.getInstance().flush()
                            return HiddenFetchOutcome.Response(result)
                        }

                        GdMusicWebPageDecisionKind.CHALLENGE -> {
                            val now = SystemClock.elapsedRealtime()
                            if (challengeSinceMs == 0L) challengeSinceMs = now
                            if (now - challengeSinceMs >= CHALLENGE_GRACE_MS) {
                                return HiddenFetchOutcome.Challenge
                            }
                        }

                        GdMusicWebPageDecisionKind.WAIT -> {
                            challengeSinceMs = 0L
                        }
                    }
                }
            }
            delay(POLL_INTERVAL_MS)
        }
        NPLogger.w(TAG, "隐藏WebView未在期限内取得GD Music响应")
        return null
    }

    private suspend fun readProbe(webView: WebView): GdMusicWebPageProbe? {
        val deferred = CompletableDeferred<String?>()
        webView.evaluateJavascript(GdMusicWebPageProbeReader.SCRIPT) { value ->
            deferred.complete(value)
        }
        val raw = withTimeoutOrNull(JS_EVAL_TIMEOUT_MS) { deferred.await() } ?: return null
        return GdMusicWebPageProbeReader.decode(raw)
    }

    private fun destroyWebView(view: WebView) {
        runCatching { view.stopLoading() }
        runCatching { view.webChromeClient = null }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { view.destroy() }
    }
}
