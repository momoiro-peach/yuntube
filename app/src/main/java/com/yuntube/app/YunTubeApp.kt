package com.yuntube.app

import android.app.Application
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface EngineState {
    data object Preparing : EngineState
    data object Updating : EngineState
    data class Ready(val ytDlpVersion: String?) : EngineState
    data class Failed(val message: String) : EngineState
}

class YunTubeApp : Application() {

    override fun onCreate() {
        super.onCreate()
        DownloadService.createChannels(this)
        // Leftovers from a download whose process was killed mid-way.
        java.io.File(cacheDir, "dl").deleteRecursively()
        HistoryStore.init(this)
        Engine.start(this)
    }
}

/** Unpacks the bundled Python + yt-dlp + ffmpeg once per process, then tries to update yt-dlp. */
object Engine {
    private const val TAG = "YunEngine"
    private const val KEY_LAST_UPDATE = "last_ytdlp_update"
    private const val UPDATE_INTERVAL_MS = 24L * 60 * 60 * 1000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<EngineState>(EngineState.Preparing)
    val state: StateFlow<EngineState> = _state

    fun start(app: Application) {
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
            } catch (e: Exception) {
                Log.e(TAG, "init failed", e)
                _state.value = EngineState.Failed(e.message ?: "엔진 초기화 실패")
                return@launch
            }
            // YouTube changes often and old yt-dlp builds stop working, so keep yt-dlp fresh.
            // Check at most once a day (GitHub API rate limits); only block the UI on that check.
            val prefs = app.getSharedPreferences("engine", Application.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (now - prefs.getLong(KEY_LAST_UPDATE, 0L) > UPDATE_INTERVAL_MS) {
                _state.value = EngineState.Updating
                try {
                    YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
                    prefs.edit().putLong(KEY_LAST_UPDATE, now).apply()
                } catch (e: Exception) {
                    Log.w(TAG, "yt-dlp update failed, using current version", e)
                }
            }
            _state.value = EngineState.Ready(YoutubeDL.getInstance().version(app))
        }
    }
}
