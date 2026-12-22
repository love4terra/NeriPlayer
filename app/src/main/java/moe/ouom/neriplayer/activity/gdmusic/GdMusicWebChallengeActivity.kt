package moe.ouom.neriplayer.activity.gdmusic

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.ouom.neriplayer.R
import moe.ouom.neriplayer.activity.enableNeriEdgeToEdge
import moe.ouom.neriplayer.common.R as CoreCommonR
import moe.ouom.neriplayer.common.logging.NPLogger
import moe.ouom.neriplayer.core.gdmusic.GdMusicWebChallengeCoordinator
import moe.ouom.neriplayer.core.gdmusic.GdMusicWebPageDecisionKind
import moe.ouom.neriplayer.core.gdmusic.GdMusicWebPageProbe
import moe.ouom.neriplayer.core.gdmusic.GdMusicWebPageProbeReader
import moe.ouom.neriplayer.core.gdmusic.gdMusicWebViewRequestHeaders
import moe.ouom.neriplayer.platform.gdmusic.GdMusicWebFetchResult

/**
 * Shows the actual Cloudflare challenge page inside a native WebView and
 * returns the API response read from that same document after verification.
 */
class GdMusicWebChallengeActivity : ComponentActivity() {
    companion object {
        const val EXTRA_REQUEST_ID = "gd_music_web_challenge_request_id"
        const val EXTRA_URL = "gd_music_web_challenge_url"
        private const val TAG = "NERI-GdMusicWebView"
        private const val POLL_INTERVAL_MS = 350L
        private const val TIMEOUT_MS = 5 * 60 * 1000L
    }

    private var requestId: String = ""
    private var requestUrl: String = ""
    private var webView: WebView? = null
    private var completed: Boolean = false
    private var pageStarted: Boolean = false
    private var pageFinished: Boolean = false
    private var httpErrorStatus: Int? = null
    private var rendererGone: Boolean = false
    private var pollJob: Job? = null
    private var timeoutJob: Job? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
        requestUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (requestId.isBlank() || requestUrl.isBlank() ||
            GdMusicWebChallengeCoordinator.forRequest(requestId) == null
        ) {
            finish()
            return
        }

        GdMusicWebChallengeCoordinator.markStarted(requestId)
        enableNeriEdgeToEdge()

        val root = buildContent()
        setContentView(root)
        val sidePadding = dp(16)
        val topPadding = dp(12)
        val bottomPadding = dp(12)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(
                sidePadding + bars.left,
                topPadding + bars.top,
                sidePadding + bars.right,
                bottomPadding + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)

        onBackPressedDispatcher.addCallback(this) { finishChallenge(null) }
        timeoutJob = lifecycleScope.launch {
            delay(TIMEOUT_MS)
            if (!completed) finishChallenge(null)
        }

        webView?.loadUrl(requestUrl, gdMusicWebViewRequestHeaders(requestUrl))
        pollJob = lifecycleScope.launch(Dispatchers.Main.immediate) { pollPage() }
    }

    override fun onResume() {
        super.onResume()
        webView?.let {
            it.onResume()
            it.resumeTimers()
        }
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        pollJob?.cancel()
        timeoutJob?.cancel()
        if (!completed && isFinishing) {
            GdMusicWebChallengeCoordinator.complete(requestId, null)
        }
        val view = webView
        webView = null
        if (view != null) {
            runCatching { view.stopLoading() }
            runCatching { view.webChromeClient = null }
            runCatching { view.webViewClient = WebViewClient() }
            runCatching { view.destroy() }
        }
        super.onDestroy()
    }

    private fun buildContent(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val surface = MaterialColors.getColor(
            root,
            com.google.android.material.R.attr.colorSurface,
            Color.WHITE
        )
        val onSurface = MaterialColors.getColor(
            root,
            com.google.android.material.R.attr.colorOnSurface,
            Color.BLACK
        )
        val onSurfaceVariant = MaterialColors.getColor(
            root,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            Color.DKGRAY
        )
        root.setBackgroundColor(surface)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = getString(R.string.gd_music_web_challenge_title)
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(onSurface)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val close = TextView(this).apply {
            text = getString(CoreCommonR.string.action_close)
            textSize = 15f
            setTextColor(onSurfaceVariant)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(12), dp(8), dp(8), dp(8))
            setOnClickListener { finishChallenge(null) }
        }
        header.addView(title)
        header.addView(close)

        val message = TextView(this).apply {
            text = getString(R.string.gd_music_web_challenge_message)
            textSize = 14f
            setTextColor(onSurfaceVariant)
            setPadding(0, dp(4), 0, dp(8))
        }

        val view = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                javaScriptCanOpenWindowsAutomatically = false
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    pageStarted = true
                    pageFinished = false
                    httpErrorStatus = null
                    super.onPageStarted(view, url, favicon)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    pageFinished = true
                    super.onPageFinished(view, url)
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true) {
                        httpErrorStatus = errorResponse?.statusCode
                    }
                    super.onReceivedHttpError(view, request, errorResponse)
                }

                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail
                ): Boolean {
                    rendererGone = true
                    NPLogger.w(TAG, "WebView渲染进程退出 during GD Music challenge")
                    finishChallenge(null)
                    return true
                }
            }
            this@GdMusicWebChallengeActivity.webView = this
        }

        root.addView(header)
        root.addView(message)
        root.addView(view)
        return root
    }

    private suspend fun pollPage() {
        while (!completed) {
            val view = webView
            if (!rendererGone && view != null && pageStarted) {
                val probe = readProbe(view)
                if (probe != null) {
                    val decision = GdMusicWebPageProbeReader.decide(
                        probe = probe,
                        httpErrorStatus = httpErrorStatus,
                        pageFinished = pageFinished
                    )
                    if (decision.kind == GdMusicWebPageDecisionKind.RESPONSE && decision.result != null) {
                        CookieManager.getInstance().flush()
                        finishChallenge(decision.result)
                        return
                    }
                }
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    private suspend fun readProbe(view: WebView): GdMusicWebPageProbe? {
        val deferred = kotlinx.coroutines.CompletableDeferred<String?>()
        view.evaluateJavascript(GdMusicWebPageProbeReader.SCRIPT) { value ->
            deferred.complete(value)
        }
        val raw = kotlinx.coroutines.withTimeoutOrNull(2_000L) { deferred.await() } ?: return null
        return GdMusicWebPageProbeReader.decode(raw)
    }

    private fun finishChallenge(result: GdMusicWebFetchResult?) {
        if (completed) return
        completed = true
        GdMusicWebChallengeCoordinator.complete(requestId, result)
        finish()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
