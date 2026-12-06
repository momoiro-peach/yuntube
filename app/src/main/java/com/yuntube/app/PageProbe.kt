package com.yuntube.app

import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A video found on a web page, which the user can pick from a list. */
data class PageVideo(
    val url: String,
    val title: String,
    val thumbnail: String?,
    val durationSec: Int,
    /** Short origin label such as "MP4 · cdn.example.com" or "Vimeo". */
    val source: String,
)

sealed interface ProbeResult {
    /** The link is one video (YouTube, a video site, or a page with a single video). */
    data class Single(val meta: VideoMeta) : ProbeResult

    /** The link is a page with several videos: the user picks one. */
    data class Page(val videos: List<PageVideo>) : ProbeResult
}

/**
 * Finds what can be downloaded from a link. yt-dlp is asked first: it has extractors for many
 * video sites, and its generic extractor finds <video> tags, embedded players, JSON-LD and
 * og:video on ordinary pages. When it finds nothing, the page HTML is scanned for media links.
 */
object PageProbe {
    private const val MAX_VIDEOS = 30
    private const val MAX_HTML_BYTES = 4 * 1024 * 1024
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    fun probe(url: String): ProbeResult {
        val ytdlp = runCatching { probeWithYtDlp(url) }
        ytdlp.getOrNull()?.let { return it }
        val failure = ytdlp.exceptionOrNull()!!
        // Only a "nothing found here" answer is worth a second look; DRM, private videos and
        // network errors are reported as they are.
        if (!looksUnsupported(failure)) throw failure
        val found = runCatching { scanHtml(url) }.getOrDefault(emptyList())
        if (found.isEmpty()) throw failure
        return ProbeResult.Page(found)
    }

    private fun looksUnsupported(e: Throwable): Boolean {
        val msg = e.message.orEmpty()
        return msg.contains("Unsupported URL", true) ||
            msg.contains("No video formats found", true) ||
            msg.contains("no suitable", true)
    }

    private fun probeWithYtDlp(url: String): ProbeResult {
        val request = YoutubeDLRequest(url).apply {
            addOption("-J")
            addOption("--flat-playlist")
            addOption("--no-playlist")
            addOption("--no-warnings")
        }
        val json = JSONObject(YoutubeDL.getInstance().execute(request).out)
        val entries = json.optJSONArray("entries")
        if (json.optString("_type") != "playlist" || entries == null) {
            return ProbeResult.Single(Downloader.metaFromJson(json))
        }
        val videos = (0 until entries.length())
            .mapNotNull { entries.optJSONObject(it) }
            .mapNotNull { e ->
                val entryUrl = e.optString("url").ifBlank { e.optString("webpage_url") }
                if (!entryUrl.startsWith("http")) return@mapNotNull null
                PageVideo(
                    url = entryUrl,
                    title = e.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: "",
                    thumbnail = thumbnailOf(e),
                    durationSec = e.optDouble("duration", 0.0).toInt(),
                    source = e.optString("ie_key").takeIf { it.isNotBlank() && it != "Generic" }
                        ?: hostOf(entryUrl),
                )
            }
            .distinctBy { it.url }
            .take(MAX_VIDEOS)
            .withNumberedTitles()
        if (videos.isEmpty()) error("Unsupported URL: no videos on the page")
        return ProbeResult.Page(videos)
    }

    private fun thumbnailOf(e: JSONObject): String? {
        e.optString("thumbnail").takeIf { it.startsWith("http") }?.let { return it }
        val list = e.optJSONArray("thumbnails") ?: return null
        return (list.length() - 1 downTo 0)
            .mapNotNull { list.optJSONObject(it)?.optString("url") }
            .firstOrNull { it.startsWith("http") }
    }

    // ---- HTML fallback ---------------------------------------------------------------------

    private val MEDIA_EXT = Regex("""\.(mp4|m4v|webm|mov|m3u8)(\?|#|$)""", RegexOption.IGNORE_CASE)
    private val TAG_SRC = Regex("""<(?:video|source)\b[^>]*?\ssrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val OG_VIDEO = Regex(
        """<meta\b[^>]*?(?:property|name)\s*=\s*["'](?:og:video(?::url|:secure_url)?|twitter:player:stream)["'][^>]*?content\s*=\s*["']([^"']+)["']|""" +
            """<meta\b[^>]*?content\s*=\s*["']([^"']+)["'][^>]*?(?:property|name)\s*=\s*["'](?:og:video(?::url|:secure_url)?|twitter:player:stream)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val IFRAME_SRC = Regex("""<iframe\b[^>]*?\ssrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val MEDIA_URL = Regex(
        """(?:https?:)?//[^\s"'<>()\\]+?\.(?:mp4|m4v|webm|mov|m3u8)(?:\?[^\s"'<>()\\]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE = Regex("""<title[^>]*>([^<]{1,200})</title>""", RegexOption.IGNORE_CASE)

    /** Embedded players yt-dlp can download from (ads and other iframes are left out). */
    private val VIDEO_HOSTS = listOf(
        "youtube.com", "youtube-nocookie.com", "youtu.be", "vimeo.com", "dailymotion.com",
        "tv.naver.com", "serviceapi.nmv.naver.com", "tv.kakao.com", "play-tv.kakao.com",
        "chzzk.naver.com", "twitch.tv", "streamable.com", "facebook.com/plugins/video",
        "player.bilibili.com", "rumble.com", "wistia", "jwplayer", "brightcove", "vidyard",
    )

    private fun scanHtml(pageUrl: String): List<PageVideo> {
        val html = fetchHtml(pageUrl)
            // JSON inside scripts writes "https:\/\/cdn…": unescape so the URL pattern sees it.
            .replace("\\/", "/")
            .replace("\\u002F", "/", ignoreCase = true)
            .replace("&amp;", "&")
        val base = URL(pageUrl)
        val pageTitle = TITLE.find(html)?.groupValues?.get(1)?.trim()

        val candidates = buildList {
            TAG_SRC.findAll(html).forEach { add(it.groupValues[1]) }
            OG_VIDEO.findAll(html).forEach { m -> add(m.groupValues[1].ifEmpty { m.groupValues[2] }) }
            MEDIA_URL.findAll(html).forEach { add(it.value) }
            IFRAME_SRC.findAll(html).map { it.groupValues[1] }
                .filter { src -> VIDEO_HOSTS.any { src.contains(it, ignoreCase = true) } }
                .forEach { add(it) }
        }

        return candidates
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("blob:") && !it.startsWith("data:") }
            .mapNotNull { raw -> runCatching { URL(base, raw).toString() }.getOrNull() }
            .filter { it.startsWith("http") }
            .distinct()
            .take(MAX_VIDEOS)
            .map { url ->
                val ext = MEDIA_EXT.find(url)?.groupValues?.get(1)?.uppercase()
                val name = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
                PageVideo(
                    url = url,
                    title = if (ext != null && name.isNotBlank()) name.take(80) else "",
                    thumbnail = null,
                    durationSec = 0,
                    source = listOfNotNull(if (ext == "M3U8") "스트림" else ext, hostOf(url)).joinToString(" · "),
                )
            }
            .toList()
            .withNumberedTitles(pageTitle)
    }

    private fun fetchHtml(pageUrl: String): String {
        val conn = (URL(pageUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val type = conn.contentType.orEmpty()
            if (type.isNotEmpty() && !type.contains("html", true) && !type.contains("text", true)) return ""
            conn.inputStream.use { input ->
                val buf = ByteArray(MAX_HTML_BYTES)
                var total = 0
                while (total < buf.size) {
                    val n = input.read(buf, total, buf.size - total)
                    if (n < 0) break
                    total += n
                }
                return String(buf, 0, total, Charsets.UTF_8)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun hostOf(url: String): String =
        runCatching { URL(url).host.removePrefix("www.") }.getOrDefault("")

    /** Entries without a title get "Page title · 영상 n" (or "영상 n"). */
    private fun List<PageVideo>.withNumberedTitles(pageTitle: String? = null): List<PageVideo> =
        mapIndexed { i, v ->
            if (v.title.isNotBlank()) v
            else v.copy(title = listOfNotNull(pageTitle?.take(60), "영상 ${i + 1}").joinToString(" · "))
        }
}
