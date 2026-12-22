package moe.ouom.neriplayer.core.gdmusic

import android.net.Uri
import moe.ouom.neriplayer.platform.gdmusic.GdMusicWebFetchResult
import org.json.JSONObject
import org.json.JSONTokener

internal enum class GdMusicWebPageDecisionKind {
    RESPONSE,
    CHALLENGE,
    WAIT
}

internal data class GdMusicWebPageDecision(
    val kind: GdMusicWebPageDecisionKind,
    val result: GdMusicWebFetchResult? = null
)

internal data class GdMusicWebPageProbe(
    val status: Int,
    val body: String,
    val isJson: Boolean,
    val challenge: Boolean,
    val readyState: String,
    val title: String,
    val url: String
)

/**
 * Reads a GD Music request result from a WebView's own document.
 *
 * Cloudflare's clearance is bound to the WebView that passed the challenge, so
 * the response body must come from that same document rather than from an
 * OkHttp request carrying copied cookies.
 */
internal object GdMusicWebPageProbeReader {
    /**
     * Mirrors the probe used by the MyGo host: read the DOM text, the navigation
     * response status (when Chromium supports it) and several Cloudflare markers.
     */
    val SCRIPT: String = """
        (() => {
          try {
            const bodyElement = document.body;
            const body = bodyElement ? (bodyElement.textContent || bodyElement.innerText || '') : '';
            let status = 0;
            try {
              const entries = performance.getEntriesByType('navigation');
              const navigation = entries && entries.length ? entries[0] : null;
              if (navigation && typeof navigation.responseStatus === 'number') {
                status = navigation.responseStatus;
              }
            } catch (_) {}
            let json = false;
            try {
              const value = JSON.parse(body);
              json = value !== null && typeof value === 'object';
            } catch (_) {}
            const html = document.documentElement ? document.documentElement.innerHTML : '';
            const title = document.title || '';
            let challenge = false;
            try {
              const haystack = title + ' ' + html.slice(0, 50000) + ' ' + body.slice(0, 20000);
              challenge = /challenge-platform|cf-chl|cf-turnstile|cf_chl_opt|Just a moment|Verify you are human|Checking your browser|Attention Required|请稍候|正在检查|请验证您是真人/i.test(haystack);
              if (!challenge) {
                challenge = typeof window._cf_chl_opt !== 'undefined'
                  || document.querySelector('script[src*="/cdn-cgi/challenge-platform"]') !== null;
              }
            } catch (_) {}
            return JSON.stringify({
              status,
              body,
              json,
              challenge,
              readyState: document.readyState || '',
              title,
              url: location.href
            });
          } catch (_) {
            return '';
          }
        })()
    """.trimIndent()

    fun decode(raw: String?): GdMusicWebPageProbe? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value == "null") return null
        val payload = runCatching {
            when (val parsed = JSONTokener(value).nextValue()) {
                is String -> JSONObject(parsed)
                is JSONObject -> parsed
                else -> null
            }
        }.getOrNull() ?: return null
        return GdMusicWebPageProbe(
            status = payload.optInt("status", 0).takeIf { it in 100..599 } ?: 0,
            body = payload.optString("body", ""),
            isJson = payload.optBoolean("json", false),
            challenge = payload.optBoolean("challenge", false),
            readyState = payload.optString("readyState", ""),
            title = payload.optString("title", ""),
            url = payload.optString("url", "")
        )
    }

    fun decide(
        probe: GdMusicWebPageProbe,
        httpErrorStatus: Int?,
        pageFinished: Boolean
    ): GdMusicWebPageDecision {
        val status = probe.status.takeIf { it in 100..599 }
            ?: httpErrorStatus?.takeIf { it in 100..599 }
            ?: 0

        // A JSON error response (for example the signed API's 401) is a real
        // response, not a Cloudflare challenge document.
        if (probe.isJson) {
            return GdMusicWebPageDecision(
                kind = GdMusicWebPageDecisionKind.RESPONSE,
                result = GdMusicWebFetchResult(status.takeIf { it > 0 } ?: 200, probe.body)
            )
        }
        if (probe.challenge || status == 403 || status == 503) {
            return GdMusicWebPageDecision(GdMusicWebPageDecisionKind.CHALLENGE)
        }

        val documentComplete = probe.readyState == "complete" || pageFinished
        if (status in 200..299 && documentComplete) {
            return GdMusicWebPageDecision(
                kind = GdMusicWebPageDecisionKind.RESPONSE,
                result = GdMusicWebFetchResult(status, probe.body)
            )
        }
        if (status in 300..599 && documentComplete) {
            return GdMusicWebPageDecision(
                kind = GdMusicWebPageDecisionKind.RESPONSE,
                result = GdMusicWebFetchResult(status, probe.body)
            )
        }
        // Older WebView providers do not expose navigation.responseStatus.
        // Plain-text endpoints (player.js, /time, crc32.min.js) are still
        // identifiable once the document has finished loading.
        if (status == 0 && documentComplete && probe.body.isNotBlank()) {
            return GdMusicWebPageDecision(
                kind = GdMusicWebPageDecisionKind.RESPONSE,
                result = GdMusicWebFetchResult(200, probe.body)
            )
        }
        return GdMusicWebPageDecision(GdMusicWebPageDecisionKind.WAIT)
    }
}

/**
 * Request headers that mirror the headers used by the OkHttp web-line request.
 * User-Agent is intentionally left to WebView's own default.
 */
internal fun gdMusicWebViewRequestHeaders(url: String): Map<String, String> {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return emptyMap()
    val scheme = uri.scheme?.lowercase()?.takeIf { it == "https" || it == "http" } ?: return emptyMap()
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return emptyMap()
    val authority = if (uri.port != -1) "$host:${uri.port}" else host
    val origin = "$scheme://$authority"
    return linkedMapOf(
        "Referer" to "$origin/",
        "Origin" to origin,
        "Accept" to "application/json, text/plain, */*"
    )
}
