package com.moavideo.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Running(val percent: Float, val etaSec: Long, val phase: String) : DownloadState
    data class Done(val uri: Uri, val fileHint: String) : DownloadState
    data class Error(val message: String) : DownloadState
}

data class UiState(
    val url: String = "",
    val quality: Quality = Quality.P1080,
    val loadingInfo: Boolean = false,
    val info: VideoMeta? = null,
    val infoError: String? = null,
    val download: DownloadState = DownloadState.Idle,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui
    val engine: StateFlow<EngineState> = Engine.state

    private var infoJob: Job? = null
    private var downloadJob: Job? = null
    @Volatile private var processId: String? = null
    @Volatile private var cancelRequested = false

    fun onUrlChange(url: String) {
        _ui.update { it.copy(url = url.trim(), info = null, infoError = null) }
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
        _ui.update { it.copy(loadingInfo = true, info = null, infoError = null) }
        infoJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Downloader.fetchInfo(url) } }
            _ui.update {
                it.copy(
                    loadingInfo = false,
                    info = result.getOrNull(),
                    infoError = result.exceptionOrNull()?.let(::friendlyError),
                )
            }
        }
    }

    fun startDownload() {
        val state = _ui.value
        if (state.download is DownloadState.Running) return
        if (engine.value !is EngineState.Ready) return
        if (!UrlCheck.isYouTube(state.url)) {
            _ui.update { it.copy(download = DownloadState.Error("유튜브 영상 주소를 입력해 주세요")) }
            return
        }
        val id = UUID.randomUUID().toString()
        processId = id
        cancelRequested = false
        _ui.update { it.copy(download = DownloadState.Running(0f, -1, "준비 중")) }
        downloadJob = viewModelScope.launch {
            var streams = 0
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    Downloader.download(getApplication<Application>(), state.url, state.quality, id) { p, eta, line ->
                        // A cancel pressed before the process was registered is retried here.
                        if (cancelRequested) Downloader.cancel(id)
                        // Video and audio download as separate streams, each going 0→100%.
                        if (line.contains("[download] Destination:")) streams++
                        val phase = when {
                            line.contains("[Merger]") -> "영상·음성 합치는 중"
                            line.contains("[download]") ->
                                if (streams >= 2) "음성 받는 중" else "영상 받는 중"
                            else -> null
                        }
                        _ui.update { cur ->
                            val prev = cur.download as? DownloadState.Running ?: return@update cur
                            cur.copy(
                                download = prev.copy(
                                    percent = if (p >= 0) p else prev.percent,
                                    etaSec = eta,
                                    phase = phase ?: prev.phase,
                                ),
                            )
                        }
                    }
                }
            }
            processId = null
            val canceled = cancelRequested
            cancelRequested = false
            _ui.update {
                it.copy(
                    download = result.fold(
                        onSuccess = { uri -> DownloadState.Done(uri, "Movies/MoaVideo") },
                        onFailure = { e ->
                            if (canceled || e is YoutubeDL.CanceledException) DownloadState.Idle
                            else DownloadState.Error(friendlyError(e))
                        },
                    ),
                )
            }
        }
    }

    fun cancelDownload() {
        val id = processId ?: return
        cancelRequested = true
        Downloader.cancel(id)
    }

    fun onPermissionDenied() = _ui.update {
        it.copy(download = DownloadState.Error("영상을 저장하려면 저장공간 권한이 필요합니다"))
    }

    fun dismissResult() = _ui.update { it.copy(download = DownloadState.Idle) }

    override fun onCleared() {
        cancelDownload()
        super.onCleared()
    }

    private fun friendlyError(e: Throwable): String {
        val msg = e.message.orEmpty()
        return when {
            msg.contains("Private video", true) -> "비공개 영상이라 받을 수 없습니다"
            msg.contains("Sign in to confirm your age", true) -> "연령 제한 영상이라 받을 수 없습니다"
            msg.contains("Video unavailable", true) -> "영상을 찾을 수 없습니다"
            msg.contains("Unable to resolve host", true) ||
                msg.contains("Failed to resolve", true) -> "인터넷 연결을 확인해 주세요"
            msg.isBlank() -> "알 수 없는 오류가 발생했습니다"
            else -> msg.lineSequence().lastOrNull { it.contains("ERROR") }?.substringAfter("ERROR:")?.trim()
                ?: msg.take(300)
        }
    }
}

object UrlCheck {
    private val pattern = Regex(
        """^(https?://)?((www|m|music)\.)?(youtube\.com/(watch\?|shorts/|live/|embed/)|youtu\.be/)\S+""",
        RegexOption.IGNORE_CASE,
    )

    fun isYouTube(url: String): Boolean = pattern.containsMatchIn(url.trim())
}
