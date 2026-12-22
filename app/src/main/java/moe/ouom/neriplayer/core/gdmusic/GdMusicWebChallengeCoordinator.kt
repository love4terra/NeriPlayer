package moe.ouom.neriplayer.core.gdmusic

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.ouom.neriplayer.activity.gdmusic.GdMusicWebChallengeActivity
import moe.ouom.neriplayer.common.logging.NPLogger
import moe.ouom.neriplayer.platform.gdmusic.GdMusicWebFetchResult
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Connects the background WebView fetcher with the visible challenge activity.
 * The pending request lives in process memory; [GdMusicWebViewFetcher] keeps
 * requests serialized while the activity is on screen.
 */
internal object GdMusicWebChallengeCoordinator {
    private const val TAG = "NERI-GdMusicWebView"
    private const val START_TIMEOUT_MS = 8_000L
    private const val RESULT_TIMEOUT_MS = 5 * 60 * 1000L + 30_000L

    internal class Request {
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<GdMusicWebFetchResult?>()
    }

    private val pending = ConcurrentHashMap<String, Request>()

    fun forRequest(id: String): Request? = pending[id]

    suspend fun fetch(context: Context, url: String): GdMusicWebFetchResult? {
        val id = UUID.randomUUID().toString()
        val request = Request()
        pending[id] = request
        if (!launch(context, id, url)) {
            pending.remove(id)
            return null
        }
        val shown = withTimeoutOrNull(START_TIMEOUT_MS) { request.started.await() } != null
        if (!shown) {
            pending.remove(id)
            NPLogger.w(TAG, "Cloudflare验证页面没有启动（id=$id）")
            return null
        }
        val result = try {
            withTimeoutOrNull(RESULT_TIMEOUT_MS) { request.result.await() }
        } finally {
            pending.remove(id)
        }
        if (result == null) NPLogger.w(TAG, "Cloudflare验证未在期限内完成（id=$id）")
        return result
    }

    private suspend fun launch(context: Context, id: String, url: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val intent = Intent(context, GdMusicWebChallengeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(GdMusicWebChallengeActivity.EXTRA_REQUEST_ID, id)
                putExtra(GdMusicWebChallengeActivity.EXTRA_URL, url)
            }
            try {
                context.startActivity(intent)
                true
            } catch (t: Exception) {
                NPLogger.w(TAG, "无法打开Cloudflare验证页面：${t.message}", t)
                false
            }
        }

    fun markStarted(id: String) {
        pending[id]?.started?.complete(Unit)
    }

    fun complete(id: String, result: GdMusicWebFetchResult?) {
        val request = pending.remove(id) ?: return
        request.result.complete(result)
    }
}
