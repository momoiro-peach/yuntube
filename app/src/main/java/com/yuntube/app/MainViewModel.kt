package com.yuntube.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiState(
    val url: String = "",
    val quality: Quality = Quality.P1080,
    val loadingInfo: Boolean = false,
    val info: VideoMeta? = null,
    /** The URL [info] was fetched for, so stale info is never attached to another video. */
    val infoUrl: String? = null,
    val infoError: String? = null,
    /** Set by a share from another app: start the download as soon as the engine is ready. */
    val autoStart: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("ui", Context.MODE_PRIVATE)
    private val savedVideoQuality: Quality
        get() = runCatching { Quality.valueOf(prefs.getString(KEY_VIDEO_QUALITY, null)!!) }
            .getOrNull()?.takeIf { !it.isAudio } ?: Quality.P1080

    private val _ui = MutableStateFlow(UiState(quality = savedVideoQuality))
    val ui: StateFlow<UiState> = _ui
    val engine: StateFlow<EngineState> = Engine.state
    val download: StateFlow<DownloadState> = DownloadManager.state
    val history: StateFlow<List<HistoryItem>> = HistoryStore.items

    private var infoJob: Job? = null

    /** MP3 was picked automatically for a YouTube Music link (not by the user). */
    private var autoMp3 = false

    init {
        // A link entered while the engine was still starting gets its info once it is ready.
        viewModelScope.launch {
            engine.collect { if (it is EngineState.Ready) maybeFetchInfo(debounce = false) }
        }
    }

    fun onUrlChange(raw: String) {
        val url = raw.trim()
        if (url == _ui.value.url) return
        _ui.update {
            // YouTube Music links default to MP3; leaving them restores the user's video quality.
            val quality = when {
                Downloader.isMusicUrl(url) -> Quality.MP3.also { autoMp3 = true }
                autoMp3 -> savedVideoQuality.also { autoMp3 = false }
                else -> it.quality
            }
            it.copy(url = url, quality = quality, info = null, infoUrl = null, infoError = null, loadingInfo = false)
        }
        maybeFetchInfo(debounce = true)
    }

    fun onQualityChange(q: Quality) {
        autoMp3 = false
        if (!q.isAudio) prefs.edit().putString(KEY_VIDEO_QUALITY, q.name).apply()
        _ui.update { it.copy(quality = q) }
    }

    /** Loads title/thumbnail for a valid link, so there is no separate "get info" step. */
    private fun maybeFetchInfo(debounce: Boolean) {
        infoJob?.cancel()
        val s = _ui.value
        if (!UrlCheck.isSupported(s.url) || s.infoUrl == s.url) return
        if (engine.value !is EngineState.Ready) return
        val url = s.url
        infoJob = viewModelScope.launch {
            if (debounce) delay(400) // typing: wait until the link is complete
            _ui.update { it.copy(loadingInfo = true, infoError = null) }
            val result = withContext(Dispatchers.IO) { runCatching { Downloader.fetchInfo(url) } }
            _ui.update {
                if (it.url != url) it
                else it.copy(
                    loadingInfo = false,
                    info = result.getOrNull(),
                    infoUrl = url,
                    infoError = result.exceptionOrNull()?.let(ErrorText::from),
                )
            }
        }
    }

    /** Returns false (and shows why) when the download cannot start. */
    fun validateForDownload(): Boolean {
        if (engine.value !is EngineState.Ready) return false
        if (!UrlCheck.isSupported(_ui.value.url)) {
            DownloadManager.showError("영상 페이지 링크(https://…)를 입력해 주세요")
            return false
        }
        return true
    }

    /** [allowMetered]: may use mobile data; otherwise waits for Wi-Fi whenever it is not there. */
    fun startDownload(allowMetered: Boolean) {
        if (!validateForDownload()) return
        val s = _ui.value
        val meta = s.info?.takeIf { s.infoUrl == s.url }
        DownloadManager.start(getApplication<Application>(), s.url, s.quality, meta?.title, meta?.thumbnail, allowMetered)
    }

    fun cancelDownload() = DownloadManager.cancel()

    fun useMobileData() = DownloadManager.useMobileData()

    fun dismissResult() = DownloadManager.dismiss()

    fun onPermissionDenied() = DownloadManager.showError("파일을 저장하려면 저장공간 권한이 필요해요")

    fun removeFromHistory(id: String) = HistoryStore.remove(id)

    /** Text shared from another app. Returns a message to show when it can't be used. */
    fun onShared(text: String): String? {
        val url = UrlCheck.extract(text) ?: return "공유한 내용에 링크가 없어요"
        if (download.value is DownloadState.Running) {
            return "이미 다른 파일을 받는 중이에요. 끝난 뒤 다시 공유해 주세요."
        }
        onUrlChange(url)
        _ui.update { it.copy(autoStart = true) }
        return null
    }

    fun consumeAutoStart() = _ui.update { it.copy(autoStart = false) }

    private companion object {
        const val KEY_VIDEO_QUALITY = "video_quality"
    }
}

object UrlCheck {
    private val pattern = Regex(
        """^(https?://)?((www|m|music)\.)?(youtube\.com/(watch\?|shorts/|live/|embed/)|youtu\.be/)\S+""",
        RegexOption.IGNORE_CASE,
    )
    private val link = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val webLink = Regex("""^https?://[^\s/]+\.[^\s/]+(/\S*)?$""", RegexOption.IGNORE_CASE)

    fun isYouTube(url: String): Boolean = pattern.containsMatchIn(url.trim())

    /**
     * Any web page link may be tried: yt-dlp knows many video sites and also finds plain video
     * files embedded in other pages. Whether a page really has a video is only known after
     * fetching its info.
     */
    fun isSupported(url: String): Boolean = isYouTube(url) || webLink.matches(url.trim())

    /** Pulls the link out of shared text such as "Title\nhttps://youtu.be/…?si=…" (YouTube first). */
    fun extract(text: String): String? {
        val links = link.findAll(text).map { it.value }.toList()
        return links.firstOrNull(::isYouTube)
            ?: links.firstOrNull(::isSupported)
            ?: text.trim().takeIf(::isSupported)
    }
}
