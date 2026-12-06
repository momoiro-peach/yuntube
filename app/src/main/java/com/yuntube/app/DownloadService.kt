package com.yuntube.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

/** Why a running download is paused. */
enum class Wait { NONE, WIFI, NETWORK }

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Running(
        val title: String?,
        val isAudio: Boolean,
        val percent: Float,
        val etaSec: Long,
        val speed: String?,
        val phase: String,
        val wait: Wait = Wait.NONE,
    ) : DownloadState
    data class Done(val uri: Uri, val title: String, val isAudio: Boolean) : DownloadState
    data class Error(val message: String) : DownloadState
}

/** Single source of truth for the (one) active download, shared by the service and the UI. */
object DownloadManager {
    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state

    @Volatile internal var processId: String? = null
    @Volatile internal var cancelRequested = false

    /** False: only transfer over Wi-Fi (unmetered); pause and wait when only mobile data is left. */
    @Volatile internal var allowMetered = false

    /** Wakes the service when the user cancels or allows mobile data while it is waiting. */
    @Volatile internal var onSignal: (() -> Unit)? = null

    fun start(
        context: Context,
        url: String,
        quality: Quality,
        title: String?,
        thumbnail: String?,
        allowMetered: Boolean,
        /** The page a picked video was found on, sent as Referer. */
        referer: String? = null,
        playlistItem: Int? = null,
    ) {
        if (_state.value is DownloadState.Running) return
        cancelRequested = false
        this.allowMetered = allowMetered
        _state.value = DownloadState.Running(title, quality.isAudio, 0f, -1, null, "준비 중")
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_URL, url)
            putExtra(DownloadService.EXTRA_QUALITY, quality.name)
            putExtra(DownloadService.EXTRA_TITLE, title)
            putExtra(DownloadService.EXTRA_THUMBNAIL, thumbnail)
            putExtra(DownloadService.EXTRA_REFERER, referer)
            putExtra(DownloadService.EXTRA_ITEM, playlistItem ?: 0)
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
        onSignal?.invoke()
    }

    /** While waiting for Wi-Fi: carry on over mobile data now. */
    fun useMobileData() {
        allowMetered = true
        onSignal?.invoke()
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
 *
 * If the connection drops, or switches to mobile data when only Wi-Fi is allowed, the transfer
 * pauses and resumes from where it stopped once a suitable network is back.
 */
class DownloadService : Service() {

    companion object {
        const val ACTION_START = "com.yuntube.app.action.START"
        const val ACTION_CANCEL = "com.yuntube.app.action.CANCEL"
        const val ACTION_USE_MOBILE = "com.yuntube.app.action.USE_MOBILE"
        const val EXTRA_URL = "url"
        const val EXTRA_QUALITY = "quality"
        const val EXTRA_TITLE = "title"
        const val EXTRA_THUMBNAIL = "thumbnail"
        const val EXTRA_REFERER = "referer"
        const val EXTRA_ITEM = "playlist_item"

        const val CHANNEL_PROGRESS = "download_progress"
        const val CHANNEL_RESULT = "download_result"
        private const val ID_PROGRESS = 1
        private const val ID_RESULT = 2

        /** Phases without a meaningful percentage (shown as an indeterminate bar). */
        const val PHASE_MERGE = "영상·음성 합치는 중"
        const val PHASE_CONVERT = "MP3로 변환 중"

        /** Automatic resumes after network trouble before giving up. */
        private const val MAX_RESUMES = 10

        private val SPEED = Regex("""at\s+([\d.]+\s*[KMG]?i?B/s)""")
        private val SPEED_UNKNOWN = Regex("""at\s+Unknown""")
        private val ETA = Regex("""ETA\s+(?:(\d+):)?(\d+):(\d+)""")
        private val NETWORK_ERROR = Regex(
            "timed out|Connection (reset|refused|aborted)|Network is unreachable|" +
                "Failed to resolve|Unable to resolve host|Temporary failure in name resolution|" +
                "Remote end closed|IncompleteRead|SSLError|EOF occurred|urlopen error|HTTP Error 5\\d\\d",
            RegexOption.IGNORE_CASE,
        )

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "다운로드 진행", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "다운로드 진행률, 속도, Wi-Fi 대기 상태"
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
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var netCheck: Job? = null
    @Volatile private var pausedForNetwork = false
    @Volatile private var timedOut = false
    /** ffmpeg merge / MP3 conversion has started: no network needed any more. */
    @Volatile private var postProcessing = false
    /** run() is publishing its result; stopping this service must not cancel anything. */
    @Volatile private var finishing = false
    private var wakeLock: PowerManager.WakeLock? = null

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onNetworkChanged()
        override fun onLost(network: Network) = onNetworkChanged()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onNetworkChanged()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadManager.onSignal = { wake.trySend(Unit) }
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(netCallback)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                DownloadManager.cancel()
                if (work?.isActive != true) stopSelf()
            }
            ACTION_USE_MOBILE -> {
                DownloadManager.useMobileData()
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
                    timedOut = false
                    finishing = false
                    val thumb = intent.getStringExtra(EXTRA_THUMBNAIL)
                    val referer = intent.getStringExtra(EXTRA_REFERER)
                    val item = intent.getIntExtra(EXTRA_ITEM, 0).takeIf { it > 0 }
                    work = scope.launch { run(url, quality, title, thumb, Source(referer, item)) }
                }
            }
            else -> if (work?.isActive != true) stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15: the dataSync time budget ran out. Stop promptly or the system kills the app. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        timedOut = true
        DownloadManager.cancel()
        finish()
    }

    override fun onDestroy() {
        // run() blocks on the yt-dlp process, so cancelling the scope alone would not stop it.
        if (work?.isActive == true && !finishing) DownloadManager.cancel()
        DownloadManager.onSignal = null
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Network changed. While yt-dlp is transferring, pause it if the connection is gone or only
     * mobile data is left without permission to use it. Checked after a short delay so a quick
     * hand-over between networks does not interrupt anything.
     */
    private fun onNetworkChanged() {
        wake.trySend(Unit)
        netCheck?.cancel()
        netCheck = scope.launch {
            delay(3000)
            val id = DownloadManager.processId ?: return@launch
            // Merging / converting runs locally; stopping it would only redo finished work.
            if (postProcessing) return@launch
            if (!Connectivity.isUsable(this@DownloadService, DownloadManager.allowMetered)) {
                pausedForNetwork = true
                Downloader.cancel(id)
            }
        }
    }

    private suspend fun run(
        url: String,
        quality: Quality,
        knownTitle: String?,
        knownThumb: String?,
        source: Source,
    ) {
        val id = UUID.randomUUID().toString()
        val workDir = File(cacheDir, "dl/$id")
        var title = knownTitle
        var thumbnail = knownThumb

        val result = runCatching {
            var resumes = 0
            while (true) {
                if (!awaitNetwork()) throw YoutubeDL.CanceledException()
                // Title/thumbnail are needed for the notification and the saved list.
                if (title == null) {
                    runCatching { Downloader.fetchInfo(url, source.referer, source.playlistItem) }.getOrNull()?.let { info ->
                        title = info.title
                        thumbnail = info.thumbnail
                        DownloadManager.updateRunning { it.copy(title = info.title) }
                    }
                }
                // Cancel pressed while the video info was still loading.
                if (DownloadManager.cancelRequested) throw YoutubeDL.CanceledException()

                pausedForNetwork = false
                postProcessing = false
                DownloadManager.processId = id
                acquireWakeLock()
                val attempt = runCatching { transfer(url, quality, workDir, id, source) }
                releaseWakeLock()
                DownloadManager.processId = null

                val failure = attempt.exceptionOrNull() ?: return@runCatching attempt.getOrThrow()
                if (DownloadManager.cancelRequested) throw failure
                // We paused it on purpose (Wi-Fi gone): not a failure, wait and resume. No limit.
                if (pausedForNetwork) continue
                // The transfer itself failed: retry only if it looks like a connection problem.
                val networkTrouble = !Connectivity.isUsable(this, DownloadManager.allowMetered) ||
                    NETWORK_ERROR.containsMatchIn(failure.message.orEmpty())
                if (!networkTrouble) throw failure
                if (++resumes > MAX_RESUMES) throw RetryLimitException()
                delay(3000) // let the connection settle before retrying
                DownloadManager.updateRunning { it.copy(phase = "이어받기 준비 중", speed = null, etaSec = -1) }
            }
            @Suppress("UNREACHABLE_CODE")
            throw IllegalStateException("unreachable")
        }
        workDir.deleteRecursively()
        val canceled = DownloadManager.cancelRequested
        DownloadManager.cancelRequested = false

        val finalTitle = title ?: if (quality.isAudio) "음원" else "영상"
        // Leave the foreground before publishing the result, so a new download started from
        // the result screen is not swallowed by this service stopping itself.
        finishing = true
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
                DownloadManager.set(DownloadState.Done(uri, finalTitle, quality.isAudio))
                // file:// Uris (Android 8–9 fallback) cannot be handed to other apps.
                val tap = if (uri.scheme == "file") appIntent() else openIntent(uri, quality.isAudio)
                postResult("저장 완료", finalTitle, tap)
            },
            onFailure = { e ->
                when {
                    timedOut -> {
                        val msg = "안드로이드의 백그라운드 시간 제한으로 중단됐어요. 다시 시도해 주세요."
                        DownloadManager.set(DownloadState.Error(msg))
                        postResult("다운로드 중단", msg, appIntent())
                    }
                    canceled -> DownloadManager.set(DownloadState.Idle)
                    else -> {
                        val msg = ErrorText.from(e)
                        DownloadManager.set(DownloadState.Error(msg))
                        postResult("다운로드 실패", msg, appIntent())
                    }
                }
            },
        )
    }

    /** Suspends until a usable network is there. Returns false if the user cancelled meanwhile. */
    private suspend fun awaitNetwork(): Boolean {
        var waiting = false
        while (true) {
            if (DownloadManager.cancelRequested) return false
            if (Connectivity.isUsable(this, DownloadManager.allowMetered)) {
                if (waiting) {
                    DownloadManager.updateRunning { it.copy(wait = Wait.NONE, phase = "이어받는 중") }
                    notifyProgress(force = true)
                }
                return true
            }
            val reason = if (Connectivity.isUsable(this, allowMetered = true)) Wait.WIFI else Wait.NETWORK
            val current = DownloadManager.state.value as? DownloadState.Running
            if (current?.wait != reason) {
                DownloadManager.updateRunning { it.copy(wait = reason, speed = null, etaSec = -1) }
                notifyProgress(force = true)
            }
            waiting = true
            // Network callbacks and user actions wake us; the timeout is only a safety net.
            withTimeoutOrNull(60_000) { wake.receive() }
        }
    }

    /** Where a video picked from a web page came from. */
    private data class Source(val referer: String?, val playlistItem: Int?)

    private fun transfer(url: String, quality: Quality, workDir: File, id: String, source: Source): Uri {
        var streams = 0
        return Downloader.download(
            this, url, quality, workDir, id, source.referer, source.playlistItem,
        ) { p, libEta, line ->
            // A cancel or pause requested before the process was registered is retried here.
            if (DownloadManager.cancelRequested || (pausedForNetwork && !postProcessing)) Downloader.cancel(id)
            // Video and audio download as separate streams, each going 0→100%.
            if (line.contains("[download] Destination:")) streams++
            val converting = line.contains("[ExtractAudio]") || line.contains("[Metadata]")
            val merging = line.contains("[Merger]")
            val phase = when {
                converting -> PHASE_CONVERT
                merging -> PHASE_MERGE
                line.contains("[download]") -> when {
                    quality.isAudio -> "음원 받는 중"
                    streams >= 2 -> "음성 받는 중"
                    else -> "영상 받는 중"
                }
                else -> null
            }
            val busy = converting || merging
            if (busy) postProcessing = true
            val speed = SPEED.find(line)?.groupValues?.get(1)?.let(::prettySpeed)
            val speedUnknown = SPEED_UNKNOWN.containsMatchIn(line)
            // The library reads "ETA 1:02:03" as 62s; parse hours ourselves.
            val eta = ETA.find(line)?.groupValues?.let { g ->
                (g[1].toLongOrNull() ?: 0) * 3600 + g[2].toLong() * 60 + g[3].toLong()
            } ?: libEta
            DownloadManager.updateRunning { cur ->
                cur.copy(
                    percent = if (p >= 0) p else cur.percent,
                    etaSec = if (busy) -1 else eta,
                    speed = if (busy || speedUnknown) null else speed ?: cur.speed,
                    phase = phase ?: cur.phase,
                    wait = Wait.NONE,
                )
            }
            notifyProgress()
        }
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

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YunTube:download")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        lock.acquire(3 * 60 * 60 * 1000L)
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    /** Throttled to ~1 update/s: the notification system drops apps that update too often. */
    @SuppressLint("MissingPermission")
    private fun notifyProgress(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifyAt < 1000) return
        lastNotifyAt = now
        val s = DownloadManager.state.value as? DownloadState.Running ?: return
        val n = when (s.wait) {
            Wait.WIFI -> waitingNotification(s, "Wi-Fi에 연결되면 이어서 받아요", offerMobile = true)
            Wait.NETWORK -> waitingNotification(s, "인터넷에 연결되면 이어서 받아요", offerMobile = false)
            Wait.NONE -> {
                val busy = s.phase == PHASE_MERGE || s.phase == PHASE_CONVERT
                val detail = buildList {
                    if (!busy) add("${s.percent.toInt()}%")
                    s.speed?.let { add(it) }
                    if (!busy && s.etaSec > 0) add("${formatDuration(s.etaSec.toInt())} 남음")
                }.joinToString(" · ")
                val text = if (detail.isEmpty()) s.phase else "${s.phase} $detail"
                progressNotification(s.title, text, s.percent.toInt(), indeterminate = busy)
            }
        }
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

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this, requestCode,
        Intent(this, DownloadService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun baseNotification(title: String?, text: String): NotificationCompat.Builder =
        NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title ?: "다운로드")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(appIntent())

    private fun progressNotification(title: String?, text: String, percent: Int?, indeterminate: Boolean): Notification =
        baseNotification(title, text)
            .setProgress(100, (percent ?: 0).coerceIn(0, 100), indeterminate)
            .addAction(0, "취소", serviceIntent(ACTION_CANCEL, 1))
            .build()

    private fun waitingNotification(s: DownloadState.Running, text: String, offerMobile: Boolean): Notification {
        val b = baseNotification(s.title, if (s.percent > 0) "$text · ${s.percent.toInt()}% 받음" else text)
            .setProgress(100, s.percent.toInt().coerceIn(0, 100), false)
        if (offerMobile) b.addAction(0, "모바일 데이터로 받기", serviceIntent(ACTION_USE_MOBILE, 3))
        return b.addAction(0, "취소", serviceIntent(ACTION_CANCEL, 1)).build()
    }

    private fun appIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openIntent(uri: Uri, audio: Boolean): PendingIntent = PendingIntent.getActivity(
        this, 2,
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, if (audio) "audio/*" else "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** yt-dlp prints binary units (MiB/s); show them the way phones usually do (MB/s). */
    private fun prettySpeed(raw: String): String = raw.replace(" ", "").replace("iB", "B")
}

private class RetryLimitException : Exception("연결이 계속 끊겨 중단했어요. 연결을 확인하고 다시 시도해 주세요.")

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
            msg.contains("Private video", true) -> "비공개 영상이라 받을 수 없어요"
            msg.contains("Sign in to confirm your age", true) -> "연령 제한 영상이라 받을 수 없어요"
            msg.contains("Video unavailable", true) -> "영상을 찾을 수 없어요"
            msg.contains("DRM", false) -> "DRM으로 보호된 영상이라 받을 수 없어요"
            msg.contains("Unsupported URL", true) || msg.contains("No video formats found", true) ->
                "이 페이지에서 받을 수 있는 영상을 찾지 못했어요"
            msg.contains("Unable to resolve host", true) ||
                msg.contains("Failed to resolve", true) -> "인터넷 연결을 확인해 주세요"
            msg.isBlank() -> "알 수 없는 오류가 발생했어요"
            else -> msg.lineSequence().lastOrNull { it.contains("ERROR") }?.substringAfter("ERROR:")?.trim()
                ?: msg.take(300)
        }
    }
}
