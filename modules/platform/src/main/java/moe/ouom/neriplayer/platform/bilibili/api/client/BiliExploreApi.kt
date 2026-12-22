package moe.ouom.neriplayer.platform.bilibili.api.client

/*
 * NeriPlayer - A unified Android player for streaming music and videos from multiple online platforms.
 * Copyright (C) 2025-2025 NeriPlayer developers
 * https://github.com/cwuom/NeriPlayer
 *
 * This software is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this software.
 * If not, see <https://www.gnu.org/licenses/>.
 */

import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.ouom.neriplayer.data.model.bilibili.music.BiliMusicHotVideo
import moe.ouom.neriplayer.data.model.bilibili.music.BiliMusicRankSong
import moe.ouom.neriplayer.data.model.bilibili.music.BiliPagedVideoList
import moe.ouom.neriplayer.platform.bilibili.api.auth.BiliCookieSession
import moe.ouom.neriplayer.platform.bilibili.api.auth.BiliCookieSource
import moe.ouom.neriplayer.platform.bilibili.api.http.BILI_WEB_REFERER
import moe.ouom.neriplayer.platform.bilibili.api.http.BILI_WEB_USER_AGENT
import moe.ouom.neriplayer.platform.bilibili.api.http.biliCookie
import moe.ouom.neriplayer.platform.bilibili.api.http.executeBiliOrThrow
import moe.ouom.neriplayer.platform.bilibili.api.http.toBiliCookieHeader
import moe.ouom.neriplayer.platform.bilibili.api.parser.parseDynamicVideoFeed
import moe.ouom.neriplayer.platform.bilibili.api.parser.parsePopularVideosAsRankSongs
import moe.ouom.neriplayer.platform.bilibili.api.parser.parseRegionDynamicChildVideos
import moe.ouom.neriplayer.platform.bilibili.api.parser.parseRegionFeedVideos
import moe.ouom.neriplayer.platform.bilibili.api.parser.parseRegionNewlistRankVideos
import moe.ouom.neriplayer.platform.bilibili.api.parser.parseRegionRankingVideos
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Bilibili 探索页扩展接口（关注视频动态与子分区时间窗口分页排行） */
internal class BiliExploreApi(
    private val cookieRepo: BiliCookieSource,
    private val cookieSession: BiliCookieSession,
    private val http: OkHttpClient
) {
    suspend fun getPopularVideos(
        page: Int = 1,
        pageSize: Int = DEFAULT_POPULAR_PAGE_SIZE
    ): List<BiliMusicRankSong> = withContext(Dispatchers.IO) {
        val url = POPULAR_VIDEOS_URL.toHttpUrl().newBuilder()
            .addQueryParameter("pn", page.coerceAtLeast(1).toString())
            .addQueryParameter("ps", pageSize.coerceIn(1, 50).toString())
            .build()
        val data = requestJson(url).requireSuccessData("web-interface/popular")
        parsePopularVideosAsRankSongs(data)
    }

    suspend fun getMusicRegionFeedVideos(
        displayId: Int = 1,
        requestCount: Int = DEFAULT_FEED_REQUEST_COUNT
    ): List<BiliMusicHotVideo> = withContext(Dispatchers.IO) {
        val url = REGION_FEED_RCMD_URL.toHttpUrl().newBuilder()
            .addQueryParameter("display_id", displayId.coerceAtLeast(1).toString())
            .addQueryParameter("request_cnt", requestCount.coerceIn(1, 30).toString())
            .addQueryParameter("from_region", MUSIC_FEED_REGION_ID.toString())
            .addQueryParameter("device", "web")
            .addQueryParameter("plat", "30")
            .build()
        val data = requestJson(url, cookieSession.effectiveWebFeedCookies())
            .requireSuccessData("web-interface/region/feed/rcmd")
        parseRegionFeedVideos(data)
    }

    suspend fun getRegionRankingVideos(
        rid: Int,
        day: Int = 7,
        original: Int = 0
    ): List<BiliMusicHotVideo> = withContext(Dispatchers.IO) {
        val url = RANKING_REGION_URL.toHttpUrl().newBuilder()
            .addQueryParameter("rid", rid.toString())
            .addQueryParameter("day", day.toString())
            .addQueryParameter("original", original.toString())
            .build()
        val response = requestJson(url)
        val code = response.optInt("code", -1)
        if (code != 0) {
            throw IOException("Bilibili web-interface/ranking/region failed: code=$code msg=${response.optString("message")}")
        }
        val array = response.optJSONArray("data") ?: JSONArray()
        parseRegionRankingVideos(array)
    }

    private suspend fun requestJson(
        url: okhttp3.HttpUrl,
        cookies: Map<String, String>? = null
    ): JSONObject {
        val cookieHeader = (cookies ?: cookieSession.effectiveCookies()).toBiliCookieHeader()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BILI_WEB_USER_AGENT)
            .header("Referer", BILI_WEB_REFERER)
            .header("Origin", BILI_WEB_REFERER)
            .biliCookie(cookieHeader)
            .get()
            .build()
        val body = http.newCall(req).executeBiliOrThrow().use { it.body.string() }
        return JSONObject(body)
    }

    private fun JSONObject.requireSuccessData(endpoint: String): JSONObject {
        val code = optInt("code", -1)
        if (code != 0) {
            throw IOException("Bilibili $endpoint failed: code=$code msg=${optString("message")}")
        }
        return optJSONObject("data") ?: JSONObject()
    }

    suspend fun getRegionNewlistRankVideos(
        rid: Int,
        page: Int = 1,
        pageSize: Int = DEFAULT_NEWLIST_PAGE_SIZE,
        order: String = "click",
        fallbackTname: String = ""
    ): BiliPagedVideoList = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val (timeFrom, timeTo) = buildRecentDateWindow(System.currentTimeMillis())
        val url = NEWLIST_RANK_URL.toHttpUrl().newBuilder()
            .addQueryParameter("main_ver", "v3")
            .addQueryParameter("search_type", "video")
            .addQueryParameter("view_type", "hot_rank")
            .addQueryParameter("order", order.ifBlank { "click" })
            .addQueryParameter("copy_right", "-1")
            .addQueryParameter("cate_id", rid.toString())
            .addQueryParameter("page", safePage.toString())
            .addQueryParameter("pagesize", pageSize.coerceIn(1, 50).toString())
            .addQueryParameter("time_from", timeFrom)
            .addQueryParameter("time_to", timeTo)
            .build()
        val cookieHeader = cookieSession.effectiveCookies().toBiliCookieHeader()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BILI_WEB_USER_AGENT)
            .header("Referer", BILI_WEB_REFERER)
            .header("Origin", BILI_WEB_REFERER)
            .biliCookie(cookieHeader)
            .get()
            .build()
        val body = http.newCall(request).executeBiliOrThrow().use { it.body.string() }
        val response = JSONObject(body)
        val code = response.optInt("code", -1)
        if (code != 0) {
            throw IOException("Bilibili newlist_rank failed: code=$code msg=${response.optString("message")}")
        }
        val data = response.optJSONObject("data") ?: JSONObject()
        parseRegionNewlistRankVideos(data, currentPage = safePage, fallbackTname = fallbackTname)
    }

    suspend fun getDynamicVideoFeed(offset: String = ""): BiliPagedVideoList = withContext(Dispatchers.IO) {
        val storedCookies = cookieRepo.getCookiesOnce()
        if (storedCookies["SESSDATA"].isNullOrBlank()) {
            return@withContext BiliPagedVideoList(
                videos = emptyList(),
                hasMore = false,
                requiresLogin = true
            )
        }
        val webCookies = cookieSession.effectiveWebFeedCookies()
        val builder = WEB_DYNAMIC_FEED_URL.toHttpUrl().newBuilder()
            .addQueryParameter("type", "video")
            .addQueryParameter("timezone_offset", "-480")
            .addQueryParameter("platform", "web")
            .addQueryParameter("features", "itemOpusStyle")
        val trimmedOffset = offset.trim()
        if (trimmedOffset.isNotEmpty()) {
            builder.addQueryParameter("offset", trimmedOffset)
        }
        val request = Request.Builder()
            .url(builder.build())
            .header("User-Agent", BILI_WEB_USER_AGENT)
            .header("Referer", DYNAMIC_REFERER)
            .header("Origin", DYNAMIC_ORIGIN)
            .biliCookie(webCookies.toBiliCookieHeader())
            .get()
            .build()
        val body = http.newCall(request).executeBiliOrThrow().use { it.body.string() }
        val response = JSONObject(body)
        val code = response.optInt("code", -1)
        if (code == BILI_CODE_NOT_LOGGED_IN) {
            return@withContext BiliPagedVideoList(
                videos = emptyList(),
                hasMore = false,
                requiresLogin = true
            )
        }
        if (code != 0) {
            throw IOException("Bilibili web-dynamic failed: code=$code msg=${response.optString("message")}")
        }
        val data = response.optJSONObject("data") ?: JSONObject()
        parseDynamicVideoFeed(data)
    }

    /** 获取音乐子分区实时动态流，支持基于 cbottom 游标的继续加载 */
    suspend fun getRegionDynamicChildVideos(
        rid: Int,
        cursor: String = "",
        fallbackTname: String = ""
    ): BiliPagedVideoList = withContext(Dispatchers.IO) {
        val trimmedCursor = cursor.trim()
        val urlBuilder = if (trimmedCursor.isEmpty()) {
            APP_REGION_DYNAMIC_CHILD_URL.toHttpUrl().newBuilder()
                .addQueryParameter("rid", rid.toString())
                .addQueryParameter("build", APP_BUILD_VERSION)
        } else {
            APP_REGION_DYNAMIC_CHILD_LIST_URL.toHttpUrl().newBuilder()
                .addQueryParameter("rid", rid.toString())
                .addQueryParameter("pull", "false")
                .addQueryParameter("ctime", trimmedCursor)
                .addQueryParameter("build", APP_BUILD_VERSION)
        }
        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", BILI_WEB_USER_AGENT)
            .get()
            .build()
        val body = http.newCall(request).executeBiliOrThrow().use { it.body.string() }
        val response = JSONObject(body)
        val code = response.optInt("code", -1)
        if (code != 0) {
            throw IOException("Bilibili region dynamic child failed: code=$code msg=${response.optString("message")}")
        }
        val data = response.optJSONObject("data") ?: JSONObject()
        parseRegionDynamicChildVideos(data, fallbackTname = fallbackTname)
    }

    private fun buildRecentDateWindow(nowMillis: Long): Pair<String, String> {
        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        val formatter = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = tz
        }
        val calendar = Calendar.getInstance(tz, Locale.US).apply {
            timeInMillis = nowMillis
        }
        val timeTo = formatter.format(calendar.time)
        calendar.add(Calendar.DAY_OF_MONTH, -WINDOW_DAYS)
        val timeFrom = formatter.format(calendar.time)
        return timeFrom to timeTo
    }

    private companion object {
        const val POPULAR_VIDEOS_URL = "https://api.bilibili.com/x/web-interface/popular"
        const val REGION_FEED_RCMD_URL = "https://api.bilibili.com/x/web-interface/region/feed/rcmd"
        const val RANKING_REGION_URL = "https://api.bilibili.com/x/web-interface/ranking/region"
        const val NEWLIST_RANK_URL = "https://api.bilibili.com/x/web-interface/newlist_rank"
        const val WEB_DYNAMIC_FEED_URL = "https://api.bilibili.com/x/polymer/web-dynamic/v1/feed/all"
        const val APP_REGION_DYNAMIC_CHILD_URL = "https://app.bilibili.com/x/v2/region/dynamic/child"
        const val APP_REGION_DYNAMIC_CHILD_LIST_URL = "https://app.bilibili.com/x/v2/region/dynamic/child/list"
        const val APP_BUILD_VERSION = "7000000"
        const val DYNAMIC_ORIGIN = "https://t.bilibili.com"
        const val DYNAMIC_REFERER = "https://t.bilibili.com/"
        const val MUSIC_FEED_REGION_ID = 1003
        const val DEFAULT_POPULAR_PAGE_SIZE = 50
        const val DEFAULT_FEED_REQUEST_COUNT = 20
        const val DEFAULT_NEWLIST_PAGE_SIZE = 20
        const val WINDOW_DAYS = 7
        const val BILI_CODE_NOT_LOGGED_IN = -101
    }
}
