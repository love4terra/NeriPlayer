package moe.ouom.neriplayer.platform.gdmusic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.ouom.neriplayer.common.logging.NPLogger
import moe.ouom.neriplayer.data.model.netease.playback.GdMusicServiceLine
import moe.ouom.neriplayer.platform.gdmusic.GdMusicRateLimiter.RequestTier
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class GdMusicSearchTrack(
    val id: String,
    val title: String,
    val artists: List<String>,
    val album: String = "",
    val source: String = "joox",
    val durationMs: Long = 0L
)

data class GdMusicResolvedUrl(
    val url: String,
    val source: String,
    val actualBitrate: Int,
    val qualityLevel: String,
    val sizeBytes: Long = 0L,
    val headers: Map<String, String> = emptyMap()
)

/**
 * GD Studio 音乐 API 客户端（https://music-api.gdstudio.xyz/api.php）。
 * 支持网易云直连取流、多挡位音质降级、Joox 同歌名/歌手精确匹配回退与 5 分钟限流保护。
 */
class GdMusicClient(
    private val okHttpClient: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val rateLimiter: GdMusicRateLimiter = GdMusicRateLimiter(),
    private val serviceLineProvider: suspend () -> GdMusicServiceLine = { GdMusicServiceLine.DEVELOPER_API },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val webFetcher: GdMusicWebFetcher? = null
) {
    private data class GdWebSiteConfig(
        val version: String,
        val offsetMs: Long,
        val expiresAtMs: Long
    )

    private data class GdWebResponse(val code: Int, val body: String)

    private val webSiteConfigMutex = Mutex()
    private val webSiteConfigs = HashMap<GdMusicServiceLine, GdWebSiteConfig>()
    private val webDigestConstants = ConcurrentHashMap<GdMusicServiceLine, IntArray>()
    private val webViewLines = ConcurrentHashMap.newKeySet<GdMusicServiceLine>()

    companion object {
        private const val TAG = "NERI-GdMusic"
        const val DEFAULT_BASE_URL = "https://music-api.gdstudio.xyz/api.php"
        const val DEFAULT_REFERER = "https://music.gdstudio.xyz/"
        const val DEFAULT_ORIGIN = "https://music.gdstudio.xyz"
        const val NETEASE_MEDIA_REFERER = "https://music.163.com/"
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val WEB_SITE_CONFIG_TTL_MS = 10 * 60 * 1000L
        private val WEB_VERSION_REGEX =
            Regex("""\bversion\s*:\s*["'](\d{4}\.\d{1,2}\.\d{1,2})["']""")

        fun normalizePreferredQuality(preferredQuality: String?): String {
            return when (preferredQuality?.trim()?.lowercase(Locale.ROOT)) {
                "jymaster", "sky", "jyeffect", "hires", "lossless", "flac", "999", "740" -> "lossless"
                "exhigh", "hq", "320" -> "exhigh"
                "higher", "192" -> "higher"
                "standard", "128" -> "standard"
                else -> "exhigh"
            }
        }

        fun bitrateLadderForQuality(preferredQuality: String?): List<Int> {
            return when (preferredQuality?.trim()?.lowercase(Locale.ROOT)) {
                "jymaster", "sky", "jyeffect", "hires", "lossless", "flac", "999", "740" -> listOf(999, 320, 192)
                "exhigh", "hq", "320" -> listOf(320, 192, 128)
                "higher", "192" -> listOf(192, 320, 128)
                "standard", "128" -> listOf(128, 192)
                else -> listOf(320, 192, 128)
            }
        }

        fun qualityLevelForBitrate(bitrate: Int): String = when {
            bitrate >= 740 -> "lossless"
            bitrate >= 320 -> "exhigh"
            bitrate >= 192 -> "higher"
            else -> "standard"
        }

        fun isNeteaseCdnUrl(rawUrl: String?): Boolean {
            val host = rawUrl?.trim()?.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return false
            return host == "music.126.net" ||
                host.endsWith(".music.126.net") ||
                host == "126.net" ||
                host.endsWith(".126.net") ||
                host == "163.com" ||
                host.endsWith(".163.com")
        }

        fun normalizeMediaUrl(rawUrl: String?): String? {
            val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val lower = trimmed.lowercase(Locale.ROOT)
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
            if (lower.contains("/404")) return null
            return if (lower.startsWith("http://") && isNeteaseCdnUrl(trimmed)) {
                "https://${trimmed.substring(7)}"
            } else {
                trimmed
            }
        }

        fun mediaHeadersForUrl(rawUrl: String?): Map<String, String> {
            return if (isNeteaseCdnUrl(rawUrl)) {
                mapOf(
                    "Referer" to NETEASE_MEDIA_REFERER,
                    "User-Agent" to BROWSER_USER_AGENT
                )
            } else {
                emptyMap()
            }
        }
    }

    suspend fun resolveNeteaseUrl(
        songId: Long,
        title: String,
        artist: String,
        durationMs: Long = 0L,
        preferredQuality: String = "exhigh",
        allowJooxFallback: Boolean = true,
        isPrefetch: Boolean = false
    ): GdMusicResolvedUrl? = withContext(Dispatchers.IO) {
        if (songId <= 0L) return@withContext null
        val serviceLine = serviceLineProvider()
        val normalizedQuality = normalizePreferredQuality(preferredQuality)
        val cacheKey = "netease:${serviceLine.storageValue}:$songId:$normalizedQuality"
        rateLimiter.getCachedUrl(cacheKey)?.let { return@withContext it }

        if (rateLimiter.isInCooldown()) {
            NPLogger.d(TAG, "GD Music处于429冷却中，跳过 songId=$songId")
            return@withContext null
        }

        val neteaseTier = if (isPrefetch) RequestTier.PREFETCH else RequestTier.PRIMARY
        val directUrl = fetchTrackUrlWithLadder(
            source = "netease",
            trackId = songId.toString(),
            bitrates = bitrateLadderForQuality(preferredQuality),
            tier = neteaseTier,
            serviceLine = serviceLine
        )
        if (directUrl != null) {
            rateLimiter.putCachedUrl(cacheKey, directUrl)
            return@withContext directUrl
        }

        if (!allowJooxFallback || title.isBlank() || rateLimiter.isInCooldown()) {
            return@withContext null
        }

        val jooxTier = if (isPrefetch) RequestTier.PREFETCH else RequestTier.SECONDARY_FALLBACK
        val matched = searchMatchingJooxTrack(
            title = title,
            artist = artist,
            durationMs = durationMs,
            tier = jooxTier,
            serviceLine = serviceLine
        ) ?: return@withContext null

        val jooxLadder = bitrateLadderForQuality(preferredQuality)
            .map { br -> if (br > 320) 320 else br }
            .distinct()
        val jooxUrl = fetchTrackUrlWithLadder(
            source = "joox",
            trackId = matched.id,
            bitrates = jooxLadder,
            tier = jooxTier,
            serviceLine = serviceLine
        ) ?: return@withContext null

        rateLimiter.putCachedUrl(cacheKey, jooxUrl)
        jooxUrl
    }

    private suspend fun fetchTrackUrlWithLadder(
        source: String,
        trackId: String,
        bitrates: List<Int>,
        tier: RequestTier,
        serviceLine: GdMusicServiceLine
    ): GdMusicResolvedUrl? {
        for ((index, bitrate) in bitrates.withIndex()) {
            if (rateLimiter.isInCooldown()) return null
            val effectiveTier = if (index > 0 && tier == RequestTier.PRIMARY) RequestTier.PRIMARY_RETRY else tier
            if (!rateLimiter.tryAcquireSlot(effectiveTier)) return null

            val responseBody = executeApiGet(
                mapOf(
                    "types" to "url",
                    "source" to source,
                    "id" to trackId,
                    "br" to bitrate.toString()
                ),
                tier = effectiveTier,
                serviceLine = serviceLine
            ) ?: continue

            val parsed = parseResolvedUrl(
                responseBody,
                source = source,
                requestedBitrate = bitrate,
                serviceLine = serviceLine
            )
            if (parsed != null) return parsed
        }
        return null
    }

    private suspend fun searchMatchingJooxTrack(
        title: String,
        artist: String,
        durationMs: Long,
        tier: RequestTier,
        serviceLine: GdMusicServiceLine
    ): GdMusicSearchTrack? {
        val targetArtists = GdMusicTextMatcher.splitArtists(artist)
        val cacheKey = buildString {
            append(serviceLine.storageValue)
            append('|')
            append(GdMusicTextMatcher.compactText(title))
            append('|')
            append(targetArtists.joinToString(",") { GdMusicTextMatcher.compactText(it) })
        }
        val candidates = rateLimiter.getCachedJooxSearch(cacheKey) ?: run {
            if (!rateLimiter.tryAcquireSlot(tier)) return null
            val cleanTitle = GdMusicTextMatcher.stripParentheticals(title).ifBlank { title }.trim()
            val primaryArtist = targetArtists.firstOrNull().orEmpty()
            val keyword = listOf(cleanTitle, primaryArtist)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val body = executeApiGet(
                mapOf(
                    "types" to "search",
                    "source" to "joox",
                    "name" to keyword,
                    "count" to "10",
                    "pages" to "1"
                ),
                tier = tier,
                serviceLine = serviceLine
            ) ?: return null
            val parsed = parseSearchTracks(body, source = "joox")
            rateLimiter.putCachedJooxSearch(cacheKey, parsed)
            parsed
        }

        if (candidates.isEmpty()) return null
        val target = GdMusicTextMatcher.SongMatchTarget(
            title = title,
            artists = targetArtists,
            durationMs = durationMs
        )
        val wrapped = candidates.map { track ->
            GdMusicTextMatcher.SongMatchCandidate(
                item = track,
                title = track.title,
                artists = track.artists,
                durationMs = track.durationMs
            )
        }
        return GdMusicTextMatcher.findBestMatch(
            target = target,
            candidates = wrapped,
            maxDurationDiffMs = 12_000L,
            requireArtistWhenPresent = targetArtists.isNotEmpty()
        )
    }

    private suspend fun executeApiGet(
        params: Map<String, String>,
        tier: RequestTier,
        serviceLine: GdMusicServiceLine
    ): String? {
        if (serviceLine.isWebLine) return executeWebApiGet(params, serviceLine, tier)
        return executeDeveloperApiGet(params)
    }

    private fun executeDeveloperApiGet(params: Map<String, String>): String? {
        val urlBuilder = baseUrl.toHttpUrl().newBuilder()
        params.forEach { (key, value) -> urlBuilder.addQueryParameter(key, value) }
        val request = Request.Builder()
            .url(urlBuilder.build())
            .get()
            .header("Referer", DEFAULT_REFERER)
            .header("Origin", DEFAULT_ORIGIN)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .build()

        return try {
            okHttpClient.newCall(request).execute().use { response ->
                if (response.code == 429) {
                    val retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull()
                    rateLimiter.recordRateLimited(retryAfter)
                    NPLogger.w(TAG, "GD Music触发HTTP 429限流 retryAfter=$retryAfter")
                    return null
                }
                if (!response.isSuccessful) {
                    NPLogger.w(TAG, "GD Music HTTP失败 code=${response.code}")
                    return null
                }
                response.body.string()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (io: IOException) {
            NPLogger.w(TAG, "GD Music网络请求异常: ${io.message}")
            null
        } catch (t: Exception) {
            NPLogger.w(TAG, "GD Music请求异常", t)
            null
        }
    }

    /**
     * 国内/国际网页版与开发者 API 使用同一套参数名，但增加了站点校验：
     * 先读取 player.js 的版本与 /time 的服务器时间，再用站点 crc32.min.js 对应的
     * 改常量 MD5 生成 s 参数。401 先刷新站点信息，再尝试从公开脚本学习新常量。
     */
    private suspend fun executeWebApiGet(
        params: Map<String, String>,
        serviceLine: GdMusicServiceLine,
        tier: RequestTier
    ): String? {
        val base = webBaseUrl(serviceLine)
        val hostname = base.toHttpUrl().host
        var refreshed = false
        var adapted = false
        var needsSlot = false
        while (true) {
            val config = getWebSiteConfig(serviceLine, tier) ?: return null
            if (needsSlot && !rateLimiter.tryAcquireSlot(tier)) return null
            needsSlot = false

            val seconds = (clockMs() + config.offsetMs) / 1000L
            val signTarget = params["name"] ?: params["id"] ?: ""
            val signature = GdMusicWebDigest.signature(
                encoded = GdMusicWebDigest.encodeComponent(signTarget),
                hostname = hostname,
                version = config.version,
                seconds = seconds,
                constants = webDigestConstants[serviceLine] ?: GdMusicWebDigest.defaultWebConstants()
            )
            val url = buildWebApiUrl(serviceLine, params, signature)
            val response = executeWebGet(url, serviceLine) ?: return null

            when (response.code) {
                in 200..299 -> return response.body
                401 -> {
                    if (!refreshed) {
                        webSiteConfigMutex.withLock { webSiteConfigs.remove(serviceLine) }
                        refreshed = true
                        needsSlot = true
                        continue
                    }
                    if (!adapted) {
                        adapted = true
                        if (tryAdaptWebDigest(serviceLine, tier)) {
                            needsSlot = true
                            continue
                        }
                    }
                    NPLogger.w(TAG, "GD Music网页校验失败 line=${serviceLine.storageValue}")
                    return null
                }
                else -> {
                    NPLogger.w(TAG, "GD Music网页HTTP失败 code=${response.code} line=${serviceLine.storageValue}")
                    return null
                }
            }
        }
    }

    private fun webBaseUrl(serviceLine: GdMusicServiceLine): String =
        serviceLine.webBaseUrl ?: DEFAULT_ORIGIN

    private fun buildWebApiUrl(
        serviceLine: GdMusicServiceLine,
        params: Map<String, String>,
        signature: String
    ): String {
        val query = params.entries.joinToString("&") { (key, value) ->
            GdMusicWebDigest.encodeComponent(key) + "=" + GdMusicWebDigest.encodeComponent(value)
        }
        return webBaseUrl(serviceLine) + "/api.php?" + query + "&s=" + signature
    }

    /**
     * 网页线路先走普通请求；Cloudflare 签发的 clearance 只对 WebView 的浏览器
     * 上下文有效，所以第一次收到 403 时改由原生 WebView 读取响应，并在本次运行
     * 继续对该线路使用 WebView，避免每一首歌都重新撞一次 403。
     */
    private suspend fun executeWebGet(url: String, serviceLine: GdMusicServiceLine): GdWebResponse? {
        if (serviceLine in webViewLines && webFetcher != null) {
            return executeWebViewGet(url, serviceLine)
        }

        val response = executeOkHttpWebGet(url, serviceLine) ?: return null
        if (response.code != 403 || webFetcher == null) return response

        NPLogger.i(TAG, "GD Music网页请求遇到HTTP 403，切换到Android WebView line=${serviceLine.storageValue}")
        val webResponse = executeWebViewGet(url, serviceLine) ?: return response
        webViewLines.add(serviceLine)
        return webResponse
    }

    private suspend fun executeWebViewGet(
        url: String,
        serviceLine: GdMusicServiceLine
    ): GdWebResponse? {
        val fetcher = webFetcher ?: return null
        val result = try {
            fetcher.fetch(url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Exception) {
            NPLogger.w(TAG, "GD Music WebView请求异常 line=${serviceLine.storageValue}", t)
            null
        }
        if (result == null) {
            NPLogger.w(TAG, "GD Music WebView未取得响应 line=${serviceLine.storageValue}")
            return null
        }
        if (result.status !in 100..599) {
            NPLogger.w(TAG, "GD Music WebView返回无效HTTP状态 code=${result.status}")
            return null
        }
        if (result.status == 429) {
            rateLimiter.recordRateLimited()
            NPLogger.w(TAG, "GD Music WebView请求触发HTTP 429限流")
        }
        return GdWebResponse(result.status, result.body)
    }

    private fun executeOkHttpWebGet(url: String, serviceLine: GdMusicServiceLine): GdWebResponse? {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Referer", webBaseUrl(serviceLine) + "/")
            .header("Origin", webBaseUrl(serviceLine))
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .build()

        return try {
            okHttpClient.newCall(request).execute().use { response ->
                if (response.code == 429) {
                    val retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull()
                    rateLimiter.recordRateLimited(retryAfter)
                    NPLogger.w(TAG, "GD Music网页请求触发HTTP 429限流 retryAfter=$retryAfter")
                    return null
                }
                GdWebResponse(response.code, response.body.string())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (io: IOException) {
            NPLogger.w(TAG, "GD Music网页网络请求异常: ${io.message}")
            null
        } catch (t: Exception) {
            NPLogger.w(TAG, "GD Music网页请求异常", t)
            null
        }
    }

    private suspend fun getWebSiteConfig(
        serviceLine: GdMusicServiceLine,
        tier: RequestTier
    ): GdWebSiteConfig? = webSiteConfigMutex.withLock {
        val cached = webSiteConfigs[serviceLine]
        if (cached != null && clockMs() < cached.expiresAtMs) return@withLock cached

        val base = webBaseUrl(serviceLine)
        if (!rateLimiter.tryAcquireSlot(tier)) return@withLock null
        val script = executeWebGet(base + "/js/player.js", serviceLine)
        if (script == null || script.code !in 200..299) {
            NPLogger.w(TAG, "GD Music网页版本信息读取失败 code=${script?.code}")
            return@withLock null
        }
        if (!rateLimiter.tryAcquireSlot(tier)) return@withLock null
        val timeResponse = executeWebGet(base + "/time", serviceLine)
        if (timeResponse == null || timeResponse.code !in 200..299) {
            NPLogger.w(TAG, "GD Music网页服务器时间读取失败 code=${timeResponse?.code}")
            return@withLock null
        }
        val receivedAt = clockMs()
        val seconds = timeResponse.body.trim().toDoubleOrNull()
        val version = WEB_VERSION_REGEX.find(script.body)?.groupValues?.get(1)
        if (version == null || seconds == null ||
            seconds < 1_000_000_000.0 || seconds > 10_000_000_000.0
        ) {
            NPLogger.w(TAG, "GD Music网页协议信息无效 line=${serviceLine.storageValue}")
            return@withLock null
        }
        val offsetMs = (seconds * 1000.0).toLong() - receivedAt
        val config = GdWebSiteConfig(
            version = version,
            offsetMs = offsetMs,
            expiresAtMs = receivedAt + WEB_SITE_CONFIG_TTL_MS
        )
        webSiteConfigs[serviceLine] = config
        config
    }

    private suspend fun tryAdaptWebDigest(serviceLine: GdMusicServiceLine, tier: RequestTier): Boolean {
        if (!rateLimiter.tryAcquireSlot(tier)) return false
        val response = executeWebGet(webBaseUrl(serviceLine) + "/js/crc32.min.js", serviceLine)
            ?: return false
        if (response.code !in 200..299) return false
        val learned = GdMusicWebDigest.learnConstantsFromScript(response.body) ?: return false
        webDigestConstants[serviceLine] = learned
        NPLogger.d(TAG, "GD Music网页校验脚本已自动适配 line=${serviceLine.storageValue}")
        return true
    }

    internal fun parseResolvedUrl(
        rawBody: String,
        source: String,
        requestedBitrate: Int,
        serviceLine: GdMusicServiceLine = GdMusicServiceLine.DEVELOPER_API
    ): GdMusicResolvedUrl? {
        val trimmed = rawBody.trim()
        if (!trimmed.startsWith("{")) return null
        val root = try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            return null
        }
        val payload = root.optJSONObject("data") ?: root
        val rawUrl = payload.optString("url", "").trim()
        val normalizedUrl = when {
            rawUrl.isEmpty() || rawUrl == "err" -> null
            serviceLine.isWebLine && !rawUrl.lowercase(Locale.ROOT).startsWith("http") ->
                serviceLine.webBaseUrl?.toHttpUrl()?.resolve(rawUrl)?.toString()?.let(::normalizeMediaUrl)
            else -> normalizeMediaUrl(rawUrl)
        } ?: return null
        val actualBitrate = payload.optInt("br", requestedBitrate).takeIf { it > 0 } ?: requestedBitrate
        val sizeBytes = payload.optLong("size", 0L).coerceAtLeast(0L)
        return GdMusicResolvedUrl(
            url = normalizedUrl,
            source = source,
            actualBitrate = actualBitrate,
            qualityLevel = qualityLevelForBitrate(actualBitrate),
            sizeBytes = sizeBytes,
            headers = mediaHeadersForUrl(normalizedUrl)
        )
    }

    internal fun parseSearchTracks(rawBody: String, source: String): List<GdMusicSearchTrack> {
        val trimmed = rawBody.trim()
        val array: JSONArray = when {
            trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }.getOrNull()
            trimmed.startsWith("{") -> runCatching {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("data") ?: obj.optJSONArray("result")
            }.getOrNull()
            else -> null
        } ?: return emptyList()

        val result = ArrayList<GdMusicSearchTrack>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.opt("id")?.toString()?.trim().orEmpty()
            val title = item.optString("name", "").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val artists = extractArtists(item.opt("artist"))
            val album = item.optString("album", "").trim()
            val durationMs = parseDurationMs(item)
            result.add(
                GdMusicSearchTrack(
                    id = id,
                    title = title,
                    artists = artists,
                    album = album,
                    source = item.optString("source", source).ifBlank { source },
                    durationMs = durationMs
                )
            )
        }
        return result
    }

    private fun extractArtists(rawArtist: Any?): List<String> {
        return when (rawArtist) {
            is JSONArray -> buildList {
                for (i in 0 until rawArtist.length()) {
                    val item = rawArtist.opt(i)
                    val name = when (item) {
                        is JSONObject -> item.optString("name", "").trim()
                        else -> item?.toString()?.trim().orEmpty()
                    }
                    if (name.isNotEmpty()) add(name)
                }
            }
            is String -> GdMusicTextMatcher.splitArtists(rawArtist)
            else -> emptyList()
        }
    }

    private fun parseDurationMs(item: JSONObject): Long {
        val dt = item.optLong("dt", 0L)
        if (dt > 0L) return dt
        val duration = item.optLong("duration", 0L)
        if (duration > 0L) {
            return if (duration <= 3_600L) duration * 1000L else duration
        }
        val time = item.optLong("time", 0L)
        if (time > 0L) {
            return if (time <= 3_600L) time * 1000L else time
        }
        return 0L
    }
}
