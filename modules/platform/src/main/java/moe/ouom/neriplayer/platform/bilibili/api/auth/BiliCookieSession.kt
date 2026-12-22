package moe.ouom.neriplayer.platform.bilibili.api.auth

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.ouom.neriplayer.common.logging.NPLogger
import moe.ouom.neriplayer.platform.bilibili.api.http.BILI_FINGERPRINT_URL
import moe.ouom.neriplayer.platform.bilibili.api.http.BILI_FINGERPRINT_USER_AGENT
import moe.ouom.neriplayer.platform.bilibili.api.http.executeBiliOrThrow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal class BiliCookieSession(
    private val cookieRepo: BiliCookieSource,
    private val http: OkHttpClient
) {
    private val anonymousCookieMutex = Mutex()

    @Volatile
    private var cachedAnonymousCookies: Map<String, String>? = null

    @Volatile
    private var anonymousCookiesCachedAt = 0L

    suspend fun effectiveCookies(): Map<String, String> {
        val stored = cookieRepo.getCookiesOnce()
        return if (stored.isNotEmpty()) stored else ensureAnonymousCookies()
    }

    /** 已登录但缺少 `buvid3` 时补齐 `bili_ticket` 与 `buvid3`，供网页动态接口鉴权 */
    suspend fun effectiveWebFeedCookies(): Map<String, String> = withContext(Dispatchers.IO) {
        val stored = cookieRepo.getCookiesOnce()
        if (stored.isEmpty()) return@withContext ensureAnonymousCookies()
        if (!stored["buvid3"].isNullOrBlank()) return@withContext stored
        val out = LinkedHashMap<String, String>(stored)
        val request = Request.Builder()
            .url(BILI_WEB_HOME_URL)
            .header("User-Agent", BILI_FINGERPRINT_USER_AGENT)
            .get()
            .build()
        try {
            http.newCall(request).executeBiliOrThrow().use { response ->
                collectSetCookiePairs(response.headers("Set-Cookie"), out)
                response.priorResponse?.let { prior ->
                    collectSetCookiePairs(prior.headers("Set-Cookie"), out)
                }
            }
        } catch (_: IOException) {
        }
        if (out["buvid3"].isNullOrBlank()) {
            out.putAll(fetchAnonymousCookies())
        }
        out
    }

    private fun collectSetCookiePairs(headers: List<String>, target: MutableMap<String, String>) {
        headers.forEach { raw ->
            val pair = raw.substringBefore(';').trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val key = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (key.isNotBlank() && value.isNotBlank()) {
                    target[key] = value
                }
            }
        }
    }

    private suspend fun ensureAnonymousCookies(): Map<String, String> {
        freshAnonymousCookies(System.currentTimeMillis())?.let { return it }
        return anonymousCookieMutex.withLock {
            val lockedNow = System.currentTimeMillis()
            freshAnonymousCookies(lockedNow)?.let { return@withLock it }
            fetchAnonymousCookies().also { cookies ->
                cachedAnonymousCookies = cookies
                anonymousCookiesCachedAt = lockedNow
                NPLogger.d("NERI-BiliClient", "匿名设备 Cookie 已刷新: keys=${cookies.keys}")
            }
        }
    }

    private fun freshAnonymousCookies(now: Long): Map<String, String>? =
        cachedAnonymousCookies?.takeIf { now - anonymousCookiesCachedAt < ANONYMOUS_COOKIE_CACHE_MS }

    private suspend fun fetchAnonymousCookies(): Map<String, String> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(BILI_FINGERPRINT_URL)
            .header("User-Agent", BILI_FINGERPRINT_USER_AGENT)
            .get()
            .build()
        val data = http.newCall(request).executeBiliOrThrow().use { response ->
            JSONObject(response.body.string()).optJSONObject("data") ?: JSONObject()
        }
        listOf(
            "buvid3" to data.optString("b_3", data.optString("buvid3", "")),
            "buvid4" to data.optString("b_4", data.optString("buvid4", "")),
            "buvid_fp" to data.optString("buvid_fp", ""),
            "buvid_fp_plain" to data.optString("buvid_fp_plain", ""),
            "b_lsid" to data.optString("b_lsid", "")
        ).filter { (_, value) -> value.isNotBlank() }.toMap()
    }

    private companion object {
        const val ANONYMOUS_COOKIE_CACHE_MS = 60 * 60 * 1000L
        const val BILI_WEB_HOME_URL = "https://www.bilibili.com/"
    }
}
