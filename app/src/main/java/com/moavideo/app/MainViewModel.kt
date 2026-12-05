package com.moavideo.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui
    val engine: StateFlow<EngineState> = Engine.state
    val download: StateFlow<DownloadState> = DownloadManager.state
    val history: StateFlow<List<HistoryItem>> = HistoryStore.items

    private var infoJob: Job? = null

    fun onUrlChange(url: String) {
        _ui.update { it.copy(url = url.trim(), info = null, infoUrl = null, infoError = null) }
    }

    fun onQualityChange(q: Quality) = _ui.update { it.copy(quality = q) }

    fun fetchInfo() {
        if (engine.value !is EngineState.Ready) return
        val url = _ui.value.url
        if (!UrlCheck.isYouTube(url)) {
            _ui.update { it.copy(infoError = "유튜브 영상 주소를 입력해 주세요") }
            return
        }
        infoJob?.cancel()
        _ui.update { it.copy(loadingInfo = true, info = null, infoUrl = null, infoError = null) }
        infoJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Downloader.fetchInfo(url) } }
            _ui.update {
                it.copy(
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
        if (!UrlCheck.isYouTube(_ui.value.url)) {
            DownloadManager.showError("유튜브 영상 주소를 입력해 주세요")
            return false
        }
        return true
    }

    fun startDownload() {
        if (!validateForDownload()) return
        val s = _ui.value
        val meta = s.info?.takeIf { s.infoUrl == s.url }
        DownloadManager.start(getApplication<Application>(), s.url, s.quality, meta?.title, meta?.thumbnail)
    }

    fun cancelDownload() = DownloadManager.cancel()

    fun dismissResult() = DownloadManager.dismiss()

    fun onPermissionDenied() = DownloadManager.showError("영상을 저장하려면 저장공간 권한이 필요합니다")

    fun removeFromHistory(id: String) = HistoryStore.remove(id)

    /** Text shared from another app. Returns a message to show when it can't be used. */
    fun onShared(text: String): String? {
        val url = UrlCheck.extract(text) ?: return "유튜브 영상 링크가 아니에요"
        if (download.value is DownloadState.Running) {
            return "이미 다른 영상을 받는 중이에요. 끝난 뒤 다시 공유해 주세요."
        }
        onUrlChange(url)
        _ui.update { it.copy(autoStart = true) }
        return null
    }

    fun consumeAutoStart() = _ui.update { it.copy(autoStart = false) }
}

object UrlCheck {
    private val pattern = Regex(
        """^(https?://)?((www|m|music)\.)?(youtube\.com/(watch\?|shorts/|live/|embed/)|youtu\.be/)\S+""",
        RegexOption.IGNORE_CASE,
    )

    private val link = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    fun isYouTube(url: String): Boolean = pattern.containsMatchIn(url.trim())

    /** Pulls the YouTube link out of shared text such as "Title\nhttps://youtu.be/…?si=…". */
    fun extract(text: String): String? =
        link.findAll(text).map { it.value }.firstOrNull(::isYouTube)
            ?: text.trim().takeIf(::isYouTube)
}
