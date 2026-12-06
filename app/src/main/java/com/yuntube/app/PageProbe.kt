package com.yuntube.app

import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** A video found on a web page, which the user can pick from a list. */
data class PageVideo(
    val url: String,
    val title: String,
    val thumbnail: String?,
    val durationSec: Int,
    /** Short origin label such as "MP4 · cdn.example.com" or "Vimeo". */
    val source: String,
    /**
     * Position on the page (1-based) when the video has no URL of its own and can only be
     * reached as "item n of the page" ([url] is then the page itself).
     */
    val playlistItem: Int? = null,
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

    /** [processId]: lets the caller stop the yt-dlp lookup with [Downloader.cancel]. */
    fun probe(url: String, processId: String): ProbeResult {
        val ytdlp = runCatching { probeWithYtDlp(url, processId) }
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

    private fun probeWithYtDlp(url: String, processId: String): ProbeResult {
        val request = YoutubeDLRequest(url).apply {
            addOption("-J")
            addOption("--flat-playlist")
            addOption("--no-playlist")
            addOption("--no-warnings")
        }
        val json = JSONObject(YoutubeDL.getInstance().execute(request, processId).out)
        val entries = json.optJSONArray("entries")
        if (json.optString("_type") != "playlist" || entries == null) {
            return ProbeResult.Single(Downloader.metaFromJson(json))
        }
        val videos = (0 until entries.length())
            .mapNotNull { i -> entries.optJSONObject(i)?.let { i to it } }
            .mapNotNull { (i, e) ->
                val own = e.optString("url").takeIf { it.startsWith("http") }
                // Without a URL of its own (e.g. separate video+audio streams on a page), the
                // entry is downloaded as "item i of the page".
                val entryUrl = own ?: url
                PageVideo(
                    url = entryUrl,
                    title = e.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: "",
                    thumbnail = thumbnailOf(e),
                    durationSec = e.optDouble("duration", 0.0).toInt(),
                    source = e.optString("ie_key").takeIf { it.isNotBlank() && it != "Generic" }
                        ?: hostOf(entryUrl),
                    playlistItem = if (own == null) i + 1 else null,
                )
            }
            .distinctBy { it.url to it.playlistItem }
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
    // The extension must end the path (no "www.movies.com" → ".mov"); the length cap keeps a
    // huge unbroken blob (inline data, minified JSON) from making the search quadratic.
    private val MEDIA_URL = Regex(
        """(?:https?:)?//[^\s"'<>()\\]{1,1024}?\.(?:mp4|m4v|webm|mov|m3u8)(?=[?#"'\s<>()\\,;]|$)(?:\?[^\s"'<>()\\]{0,1024})?""",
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
        val (finalUrl, raw) = fetchHtml(pageUrl)
        val html = raw
            // JSON inside scripts writes "https:\/\/cdn…": unescape so the URL pattern sees it.
            .replace("\\/", "/")
            .replace("\\u002F", "/", ignoreCase = true)
            .replace("&amp;", "&")
        // Relative links are relative to where redirects ended, not to the typed link.
        val base = finalUrl
        val pageTitle = TITLE.find(html)?.groupValues?.get(1)?.let(::decodeEntities)?.trim()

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

    /** The page's HTML and the URL it was finally served from (after redirects). */
    private fun fetchHtml(pageUrl: String): Pair<URL, String> {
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
            if (type.isNotEmpty() && !type.contains("html", true) && !type.contains("text", true)) {
                return conn.url to ""
            }
            val bytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (out.size() < MAX_HTML_BYTES) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            return conn.url to String(bytes, charsetOf(type, bytes))
        } finally {
            conn.disconnect()
        }
    }

    private val CHARSET = Regex("""charset\s*=\s*["']?([\w-]+)""", RegexOption.IGNORE_CASE)

    /** From the Content-Type header, else the page's <meta charset> (Korean sites: EUC-KR). */
    private fun charsetOf(contentType: String, bytes: ByteArray): java.nio.charset.Charset {
        val name = CHARSET.find(contentType)?.groupValues?.get(1)
            ?: CHARSET.find(String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1))?.groupValues?.get(1)
        return name?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
    }

    private fun decodeEntities(s: String): String = s
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&")

    private fun hostOf(url: String): String =
        runCatching { URL(url).host.removePrefix("www.") }.getOrDefault("")

    /** Entries without a title get "Page title · 영상 n" (or "영상 n"). */
    private fun List<PageVideo>.withNumberedTitles(pageTitle: String? = null): List<PageVideo> =
        mapIndexed { i, v ->
            if (v.title.isNotBlank()) v
            else v.copy(title = listOfNotNull(pageTitle?.take(60), "영상 ${i + 1}").joinToString(" · "))
        }
}
