package com.moavideo.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Running(
        val title: String?,
        val percent: Float,
        val etaSec: Long,
        val speed: String?,
        val phase: String,
    ) : DownloadState
    data class Done(val uri: Uri, val title: String) : DownloadState
    data class Error(val message: String) : DownloadState
}

/** Single source of truth for the (one) active download, shared by the service and the UI. */
object DownloadManager {
    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state

    @Volatile internal var processId: String? = null
    @Volatile internal var cancelRequested = false

    fun start(context: Context, url: String, quality: Quality, title: String?, thumbnail: String?) {
        if (_state.value is DownloadState.Running) return
        cancelRequested = false
        _state.value = DownloadState.Running(title, 0f, -1, null, "준비 중")
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_URL, url)
            putExtra(DownloadService.EXTRA_QUALITY, quality.name)
            putExtra(DownloadService.EXTRA_TITLE, title)
            putExtra(DownloadService.EXTRA_THUMBNAIL, thumbnail)
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            // e.g. background-start restrictions: never leave the UI stuck on "running".
            _state.value = DownloadState.Error(ErrorText.from(e))
        }
    }

    fun cancel() {
        if (_state.value !is DownloadState.Running) return
        cancelRequested = true
        processId?.let { Downloader.cancel(it) }
    }

    fun dismiss() {
        if (_state.value !is DownloadState.Running) _state.value = DownloadState.Idle
    }

    fun showError(message: String) {
        if (_state.value !is DownloadState.Running) _state.value = DownloadState.Error(message)
    }

    internal fun set(state: DownloadState) {
        _state.value = state
    }

    internal fun updateRunning(transform: (DownloadState.Running) -> DownloadState.Running) {
        _state.update { cur -> if (cur is DownloadState.Running) transform(cur) else cur }
    }
}

/**
 * Runs the download as a foreground service so it keeps going after the user leaves the app,
 * and shows progress / speed / remaining time in the status-bar notification.
 */
class DownloadService : Service() {

    companion object {
        const val ACTION_START = "com.moavideo.app.action.START"
        const val ACTION_CANCEL = "com.moavideo.app.action.CANCEL"
        const val EXTRA_URL = "url"
        const val EXTRA_QUALITY = "quality"
        const val EXTRA_TITLE = "title"
        const val EXTRA_THUMBNAIL = "thumbnail"

        const val CHANNEL_PROGRESS = "download_progress"
        const val CHANNEL_RESULT = "download_result"
        private const val ID_PROGRESS = 1
        private const val ID_RESULT = 2

        private val SPEED = Regex("""at\s+([\d.]+\s*[KMG]?i?B/s)""")
        private val SPEED_UNKNOWN = Regex("""at\s+Unknown""")
        private val ETA = Regex("""ETA\s+(?:(\d+):)?(\d+):(\d+)""")

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "다운로드 진행", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "다운로드 중인 영상의 진행률과 속도"
                    setShowBadge(false)
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_RESULT, "다운로드 완료", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "다운로드 완료 또는 실패 알림"
                },
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null
    private var lastNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                DownloadManager.cancel()
                if (work?.isActive != true) stopSelf()
            }
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL)
                val quality = intent.getStringExtra(EXTRA_QUALITY)
                    ?.let { runCatching { Quality.valueOf(it) }.getOrNull() } ?: Quality.P1080
                val title = intent.getStringExtra(EXTRA_TITLE)
                // Must enter the foreground promptly after startForegroundService().
                try {
                    startInForeground(progressNotification(title, "준비 중", null, indeterminate = true))
                } catch (e: Exception) {
                    // e.g. Android 15 dataSync daily time budget used up.
                    if (work?.isActive != true) {
                        DownloadManager.set(DownloadState.Error(ErrorText.from(e)))
                        stopSelf()
                    }
                    return START_NOT_STICKY
                }
                if (url == null) {
                    finish()
                } else if (work?.isActive != true) {
                    work = scope.launch { run(url, quality, title, intent.getStringExtra(EXTRA_THUMBNAIL)) }
                }
            }
            else -> if (work?.isActive != true) stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15: the dataSync time budget ran out. Stop promptly or the system kills the app. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        DownloadManager.cancel()
        finish()
    }

    override fun onDestroy() {
        // run() blocks on the yt-dlp process, so cancelling the scope alone would not stop it.
        if (work?.isActive == true) DownloadManager.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun run(url: String, quality: Quality, knownTitle: String?, knownThumb: String?) {
        val id = UUID.randomUUID().toString()
        DownloadManager.processId = id

        // Title/thumbnail are needed for the notification and the saved-videos list.
        var title = knownTitle
        var thumbnail = knownThumb
        if (title == null) {
            runCatching { Downloader.fetchInfo(url) }.getOrNull()?.let {
                title = it.title
                thumbnail = it.thumbnail
            }
            DownloadManager.updateRunning { it.copy(title = title) }
        }

        var streams = 0
        val result = runCatching {
            // Cancel pressed while the video info was still loading.
            if (DownloadManager.cancelRequested) throw YoutubeDL.CanceledException()
            Downloader.download(this, url, quality, id) { p, libEta, line ->
                // A cancel pressed before the process was registered is retried here.
                if (DownloadManager.cancelRequested) Downloader.cancel(id)
                // Video and audio download as separate streams, each going 0→100%.
                if (line.contains("[download] Destination:")) streams++
                val merging = line.contains("[Merger]")
                val phase = when {
                    merging -> "영상·음성 합치는 중"
                    line.contains("[download]") -> if (streams >= 2) "음성 받는 중" else "영상 받는 중"
                    else -> null
                }
                val speed = SPEED.find(line)?.groupValues?.get(1)?.let(::prettySpeed)
                val speedUnknown = SPEED_UNKNOWN.containsMatchIn(line)
                // The library reads "ETA 1:02:03" as 62s; parse hours ourselves.
                val eta = ETA.find(line)?.groupValues?.let { g ->
                    (g[1].toLongOrNull() ?: 0) * 3600 + g[2].toLong() * 60 + g[3].toLong()
                } ?: libEta
                DownloadManager.updateRunning { cur ->
                    cur.copy(
                        percent = if (p >= 0) p else cur.percent,
                        etaSec = eta,
                        speed = if (merging || speedUnknown) null else speed ?: cur.speed,
                        phase = phase ?: cur.phase,
                    )
                }
                notifyProgress()
            }
        }
        DownloadManager.processId = null
        val canceled = DownloadManager.cancelRequested
        DownloadManager.cancelRequested = false

        val finalTitle = title ?: "영상"
        // Leave the foreground before publishing the result, so a new download started from
        // the result screen is not swallowed by this service stopping itself.
        finish()
        result.fold(
            onSuccess = { uri ->
                HistoryStore.add(
                    HistoryItem(
                        id = id,
                        title = finalTitle,
                        thumbnail = thumbnail,
                        uri = uri.toString(),
                        quality = quality.label,
                        sourceUrl = url,
                        savedAt = System.currentTimeMillis(),
                    ),
                )
                DownloadManager.set(DownloadState.Done(uri, finalTitle))
                // file:// Uris (Android 8–9 fallback) cannot be handed to other apps.
                postResult("저장 완료", finalTitle, if (uri.scheme == "file") appIntent() else videoIntent(uri))
            },
            onFailure = { e ->
                if (canceled || e is YoutubeDL.CanceledException) {
                    DownloadManager.set(DownloadState.Idle)
                } else {
                    val msg = ErrorText.from(e)
                    DownloadManager.set(DownloadState.Error(msg))
                    postResult("다운로드 실패", msg, appIntent())
                }
            },
        )
    }

    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, ID_PROGRESS, notification, type)
    }

    /** Throttled to ~1 update/s: the notification system drops apps that update too often. */
    @SuppressLint("MissingPermission")
    private fun notifyProgress() {
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt < 1000) return
        lastNotifyAt = now
        val s = DownloadManager.state.value as? DownloadState.Running ?: return
        val merging = s.phase.contains("합치는")
        val detail = buildList {
            if (!merging) add("${s.percent.toInt()}%")
            s.speed?.let { add(it) }
            if (!merging && s.etaSec > 0) add("${formatDuration(s.etaSec.toInt())} 남음")
        }.joinToString(" · ")
        val text = if (detail.isEmpty()) s.phase else "${s.phase} $detail"
        val n = progressNotification(s.title, text, s.percent.toInt(), indeterminate = merging)
        if (canNotify()) NotificationManagerCompat.from(this).notify(ID_PROGRESS, n)
    }

    @SuppressLint("MissingPermission")
    private fun postResult(title: String, text: String, tap: PendingIntent) {
        if (!canNotify()) return
        val n = NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(this).notify(ID_RESULT, n)
    }

    private fun canNotify(): Boolean = NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun progressNotification(title: String?, text: String, percent: Int?, indeterminate: Boolean): Notification {
        val cancel = PendingIntent.getService(
            this, 1,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title ?: "영상 다운로드")
            .setContentText(text)
            .setProgress(100, (percent ?: 0).coerceIn(0, 100), indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(appIntent())
            .addAction(0, "취소", cancel)
            .build()
    }

    private fun appIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun videoIntent(uri: Uri): PendingIntent = PendingIntent.getActivity(
        this, 2,
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** yt-dlp prints binary units (MiB/s); show them the way phones usually do (MB/s). */
    private fun prettySpeed(raw: String): String = raw.replace(" ", "").replace("iB", "B")
}

fun formatDuration(sec: Int): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

object ErrorText {
    fun from(e: Throwable): String {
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
