package com.yuntube.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File

data class VideoMeta(
    val title: String,
    val thumbnail: String?,
    val durationSec: Int,
    val uploader: String?,
    /** Highest video height YouTube offers for this video, or null if unknown. */
    val maxHeight: Int?,
)

/** What to save: a video at a maximum height, or the audio track as MP3. */
enum class Quality(val height: Int, val label: String) {
    P720(720, "720p"),
    P1080(1080, "1080p"),
    /** Highest resolution the site offers (may be 4K, VP9/AV1). */
    BEST(Int.MAX_VALUE, "최고"),
    MP3(0, "MP3"),
    ;

    val isAudio: Boolean get() = this == MP3
}

object Downloader {
    private const val SAVE_FOLDER = "YunTube"
    private val MUSIC_URL = Regex("""^(https?://)?music\.youtube\.com/""", RegexOption.IGNORE_CASE)

    private val INTERMEDIATE = Regex("""\.(f\d+(-\w+)?|temp)\.\w+$""")

    fun isMusicUrl(url: String): Boolean = MUSIC_URL.containsMatchIn(url.trim())

    /** Video info from yt-dlp's JSON (`-J`) for one video. */
    fun metaFromJson(json: JSONObject): VideoMeta {
        val formats = json.optJSONArray("formats")
        val maxHeight = formats?.let { arr ->
            (0 until arr.length())
                .mapNotNull { arr.optJSONObject(it) }
                .filter { it.optString("vcodec") != "none" }
                .maxOfOrNull { it.optInt("height", 0) }
        } ?: json.optInt("height", 0)
        return VideoMeta(
            title = json.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: "제목 없음",
            thumbnail = json.optString("thumbnail").takeIf { it.startsWith("http") },
            durationSec = json.optDouble("duration", 0.0).toInt(),
            uploader = json.optString("uploader").takeIf { it.isNotBlank() && it != "null" },
            maxHeight = maxHeight.takeIf { it > 0 },
        )
    }

    fun fetchInfo(url: String, referer: String? = null, playlistItem: Int? = null): VideoMeta {
        val request = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--playlist-items", (playlistItem ?: 1).toString())
            if (referer != null) addOption("--referer", referer)
        }
        val info = YoutubeDL.getInstance().getInfo(request)
        val maxHeight = info.formats
            ?.filter { it.vcodec != null && it.vcodec != "none" }
            ?.maxOfOrNull { it.height }
            ?.takeIf { it > 0 }
        return VideoMeta(
            title = info.title ?: "제목 없음",
            thumbnail = info.thumbnail,
            durationSec = info.duration,
            uploader = info.uploader,
            maxHeight = maxHeight,
        )
    }

    /**
     * Format selector: best video at or below [Quality.height] (H.264 preferred for player
     * compatibility) merged with the best audio; falls back to progressive/best formats.
     */
    private fun videoSelector(quality: Quality): String {
        // Highest resolution first, whatever the codec; H.264 only breaks ties.
        if (quality == Quality.BEST) return "bv*+ba/b"
        val h = quality.height
        return "bv*[height<=$h][vcodec^=avc1]+ba[ext=m4a]/" +
            "bv*[height<=$h][vcodec!^=av01]+ba[ext=m4a]/" +
            "bv*[height<=$h]+ba/" +
            "b[height<=$h]/" +
            "b"
    }

    /**
     * One download attempt into [workDir], then publishes the result to Movies/ or Music/YunTube.
     * Partial files an earlier, interrupted attempt left in [workDir] are resumed by yt-dlp, so
     * the caller keeps the folder between attempts and deletes it when done.
     */
    fun download(
        context: Context,
        url: String,
        quality: Quality,
        workDir: File,
        processId: String,
        referer: String?,
        /** Which video of a page to take (1-based); the first when null. */
        playlistItem: Int?,
        onProgress: (percent: Float, etaSec: Long, line: String) -> Unit,
    ): Uri {
        workDir.mkdirs()
        val request = YoutubeDLRequest(url).apply {
            // A video picked from a page: its host often refuses requests without the page.
            if (referer != null) addOption("--referer", referer)
            addOption("--no-playlist")
            // A page with several embedded videos counts as a playlist: take only the one picked.
            addOption("--playlist-items", (playlistItem ?: 1).toString())
            addOption("--no-mtime")
            addOption("--continue")
            if (quality.isAudio) {
                addOption("-f", "ba/b")
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", "0")
                addOption("--embed-metadata")
                addOption("-o", "${workDir.absolutePath}/%(title).100B.%(ext)s")
            } else {
                addOption("-f", videoSelector(quality))
                if (quality == Quality.BEST) addOption("-S", "res,fps,vcodec:h264,acodec:aac")
                // MKV only when the streams cannot go into MP4.
                addOption("--merge-output-format", "mp4/mkv")
                addOption("-o", "${workDir.absolutePath}/%(title).100B [${quality.label}].%(ext)s")
            }
        }
        YoutubeDL.getInstance().execute(request, processId) { progress, eta, line ->
            onProgress(progress, eta, line)
        }
        val output = workDir.listFiles()
            // Skip partial files and intermediate streams (".f137.mp4", ".temp.mp4") that an
            // interrupted earlier attempt may have left next to the final file.
            ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
            ?.filter { !INTERMEDIATE.containsMatchIn(it.name) }
            ?.filter { !quality.isAudio || it.extension.equals("mp3", ignoreCase = true) }
            ?.maxByOrNull { it.length() }
            ?: error("다운로드된 파일을 찾을 수 없습니다")
        return publish(context, output, quality.isAudio)
    }

    fun cancel(processId: String) {
        YoutubeDL.getInstance().destroyProcessById(processId)
    }

    private fun publish(context: Context, file: File, audio: Boolean): Uri {
        val mime = when {
            audio -> "audio/mpeg"
            file.extension.equals("webm", true) -> "video/webm"
            file.extension.equals("mkv", true) -> "video/x-matroska"
            else -> "video/mp4"
        }
        val publicDir = if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$publicDir/$SAVE_FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = if (audio) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val uri = resolver.insert(collection, values) ?: error("저장 위치를 만들 수 없습니다")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                } ?: error("저장 파일을 열 수 없습니다")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            uri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(publicDir), SAVE_FOLDER)
            dir.mkdirs()
            var target = File(dir, file.name)
            var n = 1
            while (target.exists()) {
                target = File(dir, "${file.nameWithoutExtension} ($n).${file.extension}")
                n++
            }
            file.copyTo(target)
            // Register in MediaStore so gallery/music apps see it and we get a shareable
            // content:// Uri (file:// Uris cannot be handed to other apps).
            @Suppress("DEPRECATION")
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, target.absolutePath)
                put(MediaStore.MediaColumns.DISPLAY_NAME, target.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
            }
            val collection = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            runCatching { context.contentResolver.insert(collection, values) }
                .getOrNull()
                ?: run {
                    // The file is saved either way; fall back to a scan (the play button may not work).
                    MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
                    Uri.fromFile(target)
                }
        }
    }
}
