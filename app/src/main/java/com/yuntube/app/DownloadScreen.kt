package com.yuntube.app

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage

@Composable
fun DownloadScreen(vm: MainViewModel, listState: LazyListState) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val engine by vm.engine.collectAsStateWithLifecycle()
    val download by vm.download.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var askMobileData by remember { mutableStateOf(false) }

    // Last gate before starting: on mobile data, ask (start now / wait for Wi-Fi).
    fun startAfterNetworkCheck() {
        if (Connectivity.isOnMobileData(context)) askMobileData = true else vm.startDownload(allowMetered = false)
    }

    // Notifications are optional: the download runs either way, it just can't show progress.
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { startAfterNetworkCheck() }

    fun requestNotificationsThenStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startAfterNetworkCheck()
        }
    }

    val storageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) requestNotificationsThenStart() else vm.onPermissionDenied() }

    fun onDownloadClick() {
        if (!vm.validateForDownload()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            requestNotificationsThenStart()
        }
    }

    // Shared from another app: start once the engine is ready (it may still be unpacking).
    val ready = engine is EngineState.Ready
    LaunchedEffect(ui.autoStart, ready) {
        if (ui.autoStart && ready) {
            vm.consumeAutoStart()
            onDownloadClick()
        }
    }

    if (askMobileData) {
        val size = if (ui.quality.isAudio) "음원은 용량이 작지만" else "1080p 영상은 10분에 수백 MB가 될 수 있어"
        OneDialog(
            title = "모바일 데이터로 연결돼 있어요",
            message = "$size 데이터 요금이 나올 수 있어요.\n'Wi-Fi에서 받기'를 고르면 Wi-Fi에 연결되는 대로 자동으로 받아요.",
            actions = listOf(
                DialogAction("취소") { askMobileData = false },
                DialogAction("지금 받기") { askMobileData = false; vm.startDownload(allowMetered = true) },
                DialogAction("Wi-Fi에서 받기") { askMobileData = false; vm.startDownload(allowMetered = false) },
            ),
            onDismiss = { askMobileData = false },
        )
    }

    val running = download is DownloadState.Running
    Column(Modifier.fillMaxSize()) {
        OneUiPage(header = null, modifier = Modifier.weight(1f), state = listState) {
            if (!ready) item(key = "engine") { EngineCard(engine) }
            item(key = "link") { LinkCard(ui, enabled = !running, onChange = vm::onUrlChange) }
            if (ui.pageVideos.size > 1) {
                item(key = "page") { PageVideosCard(ui, enabled = !running, onSelect = vm::selectVideo) }
            }
            if (ui.info != null || ui.loadingInfo) item(key = "preview") { PreviewCard(ui) }
            item(key = "format") { FormatCard(ui, enabled = !running, onSelect = vm::onQualityChange) }
        }
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
            BottomPanel(
                state = download,
                canStart = ready && UrlCheck.isSupported(ui.url) && !ui.needsPick && !ui.loadingInfo,
                isAudio = ui.quality.isAudio,
                onStart = ::onDownloadClick,
                onCancel = vm::cancelDownload,
                onUseMobile = vm::useMobileData,
                onWifiSettings = { runCatching { context.startActivity(Connectivity.wifiSettingsIntent()) } },
                onDismiss = vm::dismissResult,
                onOpen = { uri, audio -> openMedia(context, uri, audio) },
            )
        }
    }
}

@Composable
private fun EngineCard(engine: EngineState) {
    RoundCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (engine is EngineState.Failed) {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            } else {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            Spacer(Modifier.width(14.dp))
            Text(
                when (engine) {
                    EngineState.Preparing -> "처음 실행이라 준비하고 있어요…"
                    EngineState.Updating -> "최신 버전인지 확인하고 있어요…"
                    is EngineState.Failed -> "준비하지 못했어요: ${engine.message}"
                    is EngineState.Ready -> ""
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun LinkCard(ui: UiState, enabled: Boolean, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val fieldColor = MaterialTheme.colorScheme.surfaceContainerHigh
    RoundCard {
        Text("링크", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        TextField(
            value = ui.url,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("유튜브·유튜브 뮤직 또는 영상 페이지 링크") },
            singleLine = true,
            enabled = enabled,
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = fieldColor,
                unfocusedContainerColor = fieldColor,
                disabledContainerColor = fieldColor,
                errorContainerColor = fieldColor,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                errorIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            trailingIcon = {
                if (ui.url.isEmpty()) {
                    IconButton(enabled = enabled, onClick = {
                        readClipboard(context)?.let { onChange(UrlCheck.extract(it) ?: it); focus.clearFocus() }
                    }) { Icon(Icons.Filled.ContentPaste, contentDescription = "붙여넣기") }
                } else {
                    IconButton(enabled = enabled, onClick = { onChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "지우기")
                    }
                }
            },
            isError = ui.infoError != null,
        )
        ui.infoError?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** The videos found on a web page: tap one to pick it for download. */
@Composable
private fun PageVideosCard(ui: UiState, enabled: Boolean, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    RoundCard {
        Text(
            "이 페이지에서 찾은 영상 ${ui.pageVideos.size}개",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (ui.needsPick) "받을 영상을 골라 주세요" else "다른 영상을 누르면 바꿀 수 있어요",
            style = MaterialTheme.typography.bodySmall,
            color = if (ui.needsPick) colors.primary else colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        ui.pageVideos.forEachIndexed { i, video ->
            val selected = i == ui.selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) colors.primaryContainer else Color.Transparent)
                    .clickable(enabled = enabled) { onSelect(i) }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (selected) "선택됨" else null,
                    tint = if (selected) colors.primary else colors.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(12.dp))
                if (video.thumbnail != null) {
                    AsyncImage(
                        model = video.thumbnail,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(80.dp)
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceContainerHigh),
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        video.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        video.source.takeIf { it.isNotBlank() },
                        video.durationSec.takeIf { it > 0 }?.let(::formatDuration),
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(ui: UiState) {
    Surface(Modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        val info = ui.info
        if (info == null) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(14.dp))
                Text("영상을 찾는 중…", style = MaterialTheme.typography.bodyMedium)
            }
            return@Surface
        }
        Column {
            if (info.thumbnail != null) {
                AsyncImage(
                    model = info.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                )
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    info.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    info.uploader,
                    info.durationSec.takeIf { it > 0 }?.let(::formatDuration),
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun FormatCard(ui: UiState, enabled: Boolean, onSelect: (Quality) -> Unit) {
    val options = Quality.entries
    RoundCard {
        Text("저장 형식", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        SegmentedPill(
            options = options.map { it.label },
            selected = options.indexOf(ui.quality),
            onSelect = { onSelect(options[it]) },
            enabled = enabled,
        )
        Spacer(Modifier.height(10.dp))
        val max = ui.info?.maxHeight
        Text(
            when {
                ui.quality.isAudio -> "음원만 MP3로 저장해요 · Music/YunTube"
                ui.quality == Quality.BEST -> (max?.let { "가장 높은 화질(${it}p)로 저장해요" } ?: "가장 높은 화질로 저장해요") +
                    " · Movies/YunTube"
                max != null && max < ui.quality.height -> "이 영상은 최대 ${max}p라 ${max}p로 저장돼요 · Movies/YunTube"
                else -> "Movies/YunTube 폴더에 저장돼요"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BottomPanel(
    state: DownloadState,
    canStart: Boolean,
    isAudio: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onUseMobile: () -> Unit,
    onWifiSettings: () -> Unit,
    onDismiss: () -> Unit,
    onOpen: (Uri, Boolean) -> Unit,
) {
    when (state) {
        DownloadState.Idle -> PillButton(
            text = if (isAudio) "MP3 받기" else "다운로드",
            onClick = onStart,
            enabled = canStart,
            icon = if (isAudio) Icons.Filled.MusicNote else Icons.Filled.Download,
            modifier = Modifier.fillMaxWidth(),
        )
        is DownloadState.Running -> when (state.wait) {
            Wait.NONE -> RunningCard(state, onCancel)
            Wait.WIFI -> WaitingCard(
                state, Icons.Filled.Wifi, "Wi-Fi 연결을 기다리는 중",
                onCancel = onCancel,
                primary = "모바일 데이터로 받기" to onUseMobile,
                onWifiSettings = onWifiSettings,
            )
            Wait.NETWORK -> WaitingCard(
                state, Icons.Outlined.CloudOff, "인터넷 연결을 기다리는 중",
                onCancel = onCancel,
                primary = null,
                onWifiSettings = onWifiSettings,
            )
        }
        is DownloadState.Done -> RoundCard {
            StatusTitle(Icons.Filled.CheckCircle, "저장했어요", MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(6.dp))
            Text(state.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (state.isAudio) "Music/YunTube" else "Movies/YunTube",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TonalPillButton("닫기", onDismiss, Modifier.weight(1f))
                PillButton(if (state.isAudio) "듣기" else "재생", { onOpen(state.uri, state.isAudio) }, Modifier.weight(1f))
            }
        }
        is DownloadState.Error -> RoundCard {
            StatusTitle(Icons.Filled.ErrorOutline, "받지 못했어요", MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(6.dp))
            Text(state.message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TonalPillButton("닫기", onDismiss, Modifier.weight(1f))
                PillButton("다시 시도", { onDismiss(); onStart() }, Modifier.weight(1f), enabled = canStart)
            }
        }
    }
}

@Composable
private fun StatusTitle(icon: ImageVector, text: String, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun RoundedProgress(percent: Float?) {
    val mod = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    if (percent == null) {
        LinearProgressIndicator(mod, trackColor = track, strokeCap = StrokeCap.Round)
    } else {
        LinearProgressIndicator(
            progress = { (percent / 100f).coerceIn(0f, 1f) },
            modifier = mod,
            trackColor = track,
            strokeCap = StrokeCap.Round,
        )
    }
}

@Composable
private fun RunningCard(s: DownloadState.Running, onCancel: () -> Unit) {
    val busy = s.phase == DownloadService.PHASE_MERGE || s.phase == DownloadService.PHASE_CONVERT
    RoundCard {
        Text(
            s.title ?: "준비 중",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(14.dp))
        RoundedProgress(if (busy || s.percent <= 0f && s.speed == null) null else s.percent)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(
                if (busy) s.phase else "${s.phase} ${s.percent.toInt()}%",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            val right = listOfNotNull(
                s.speed,
                s.etaSec.takeIf { it > 0 }?.let { "${formatDuration(it.toInt())} 남음" },
            ).joinToString(" · ")
            Text(right, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))
        TonalPillButton("취소", onCancel, Modifier.fillMaxWidth())
    }
}

@Composable
private fun WaitingCard(
    s: DownloadState.Running,
    icon: ImageVector,
    title: String,
    onCancel: () -> Unit,
    primary: Pair<String, () -> Unit>?,
    onWifiSettings: () -> Unit,
) {
    RoundCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onWifiSettings) { Text("Wi-Fi 설정") }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            buildString {
                append("연결되면 이어서 받아요")
                if (s.percent > 0f) append(" · ${s.percent.toInt()}% 받음")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        s.title?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        RoundedProgress(s.percent)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TonalPillButton("취소", onCancel, Modifier.weight(1f))
            if (primary != null) PillButton(primary.first, primary.second, Modifier.weight(1.4f))
        }
    }
}

private fun readClipboard(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
}
