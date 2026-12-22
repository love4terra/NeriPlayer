package moe.ouom.neriplayer.platform.gdmusic

/**
 * A response read by the platform WebView after a GD Music site check.
 *
 * The status comes from the main document (not from a second HTTP client), and
 * the body must be read from that same page so Cloudflare's browser-bound
 * clearance remains valid.
 */
data class GdMusicWebFetchResult(
    val status: Int,
    val body: String
)

/**
 * Performs a GD Music web request inside the app's native Android WebView.
 *
 * Implementations own cookie persistence and the interaction needed to clear
 * a Cloudflare challenge. Returning null means no response could be read
 * (verification dismissed, timeout, or WebView unavailable).
 */
interface GdMusicWebFetcher {
    suspend fun fetch(url: String): GdMusicWebFetchResult?
}
