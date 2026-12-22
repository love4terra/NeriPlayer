package moe.ouom.neriplayer.data.model.netease.playback

import java.util.Locale

const val DEFAULT_GD_MUSIC_SERVICE_LINE = "api"

/**
 * GD Music 服务线路。
 *
 * 网易云歌曲的 GD Music 解析可以使用开发者 API，也可以使用国内或国际网页版。
 * 网页版通过站点公开的版本、服务器时间与校验脚本生成请求签名，切换后只影响
 * GD Music 的解析请求，不会改变已有的播放源优先级与官方回退逻辑。
 */
enum class GdMusicServiceLine(val storageValue: String) {
    DEVELOPER_API("api"),
    DOMESTIC_WEB("domestic"),
    INTERNATIONAL_WEB("international");

    val isWebLine: Boolean
        get() = this != DEVELOPER_API

    /** 网页版同源站点根地址；开发者 API 使用 GdMusicClient 的 baseUrl。 */
    val webBaseUrl: String?
        get() = when (this) {
            DEVELOPER_API -> null
            DOMESTIC_WEB -> "https://music.gdstudio.org"
            INTERNATIONAL_WEB -> "https://music.gdstudio.xyz"
        }

    /** 写入播放缓存键的线路后缀，默认线路不改变既有缓存命名。 */
    fun cacheNamespace(): String = when (this) {
        DEVELOPER_API -> ""
        DOMESTIC_WEB -> "gd_web_domestic_v1"
        INTERNATIONAL_WEB -> "gd_web_international_v1"
    }
}

object GdMusicServiceLinePreferencePolicy {
    fun normalize(value: String?): String = fromStorage(value).storageValue

    fun fromStorage(value: String?): GdMusicServiceLine {
        return when (value?.trim()?.lowercase(Locale.ROOT)) {
            "domestic", "domestic_web", "web_domestic", "cn" -> GdMusicServiceLine.DOMESTIC_WEB
            "international", "international_web", "web_international", "intl" ->
                GdMusicServiceLine.INTERNATIONAL_WEB
            else -> GdMusicServiceLine.DEVELOPER_API
        }
    }
}
