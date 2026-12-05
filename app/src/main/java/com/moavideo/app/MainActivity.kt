package com.moavideo.app

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { MoaTheme { MainScreen(vm) } }
    }
}

private val Brand = Color(0xFFE8505B)

@Composable
private fun MoaTheme(content: @Composable () -> Unit) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(primary = Brand) else lightColorScheme(primary = Brand)
    MaterialTheme(colorScheme = scheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val engine by vm.engine.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val needsLegacyPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) vm.startDownload() else vm.onPermissionDenied() }

    fun onDownloadClick() {
        if (needsLegacyPermission && ContextCompat.checkSelfPermission(
                context, Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            vm.startDownload()
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("MoaVideo", fontWeight = FontWeight.Bold) }) }) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EngineBanner(engine)

            val running = ui.download is DownloadState.Running
            OutlinedTextField(
                value = ui.url,
                onValueChange = vm::onUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("유튜브 주소") },
                placeholder = { Text("https://youtu.be/…") },
                singleLine = true,
                enabled = !running,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.fetchInfo() }),
                trailingIcon = {
                    IconButton(enabled = !running, onClick = {
                        readClipboard(context)?.let { vm.onUrlChange(it); vm.fetchInfo() }
                    }) { Icon(Icons.Filled.ContentPaste, contentDescription = "붙여넣기") }
                },
                isError = ui.infoError != null,
                supportingText = ui.infoError?.let { { Text(it) } },
            )

            val ready = engine is EngineState.Ready
            OutlinedButton(
                onClick = vm::fetchInfo,
                enabled = ready && !running && !ui.loadingInfo && ui.url.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (ui.loadingInfo) "불러오는 중…" else "영상 정보 가져오기") }

            if (ui.loadingInfo) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                }
            }
            ui.info?.let { VideoCard(it) }

            Text("화질", style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Quality.entries.forEachIndexed { i, q ->
                    SegmentedButton(
                        selected = ui.quality == q,
                        onClick = { vm.onQualityChange(q) },
                        enabled = !running,
                        shape = SegmentedButtonDefaults.itemShape(i, Quality.entries.size),
                    ) { Text(q.label) }
                }
            }
            val max = ui.info?.maxHeight
            if (max != null && max < ui.quality.height) {
                Text(
                    "이 영상은 최대 ${max}p까지 제공되어 ${max}p로 받습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            DownloadSection(
                state = ui.download,
                canStart = ready && ui.url.isNotBlank(),
                onStart = ::onDownloadClick,
                onCancel = vm::cancelDownload,
                onDismiss = vm::dismissResult,
                onOpen = { uri -> openVideo(context, uri) },
            )

            Spacer(Modifier.height(8.dp))
            Text(
                "본인이 권리를 가졌거나 다운로드가 허용된 영상만 받아 주세요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EngineBanner(engine: EngineState) {
    val text = when (engine) {
        EngineState.Preparing -> "다운로드 엔진 준비 중…"
        EngineState.Updating -> "다운로드 엔진 업데이트 확인 중…"
        is EngineState.Failed -> "엔진 준비 실패: ${engine.message}"
        is EngineState.Ready -> return
    }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (engine !is EngineState.Failed) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(12.dp))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun VideoCard(info: VideoMeta) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            if (info.thumbnail != null) {
                AsyncImage(
                    model = info.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)),
                )
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(info.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(
                    info.uploader,
                    info.durationSec.takeIf { it > 0 }?.let(::formatDuration),
                    info.maxHeight?.let { "최대 ${it}p" },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DownloadSection(
    state: DownloadState,
    canStart: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpen: (android.net.Uri) -> Unit,
) {
    when (state) {
        DownloadState.Idle -> Button(onClick = onStart, enabled = canStart, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(Icons.Filled.Download, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("다운로드")
        }
        is DownloadState.Running -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(
                progress = { (state.percent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            val eta = if (state.etaSec > 0) " · 남은 시간 ${formatDuration(state.etaSec.toInt())}" else ""
            Text("${state.phase} ${state.percent.toInt()}%$eta", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("취소") }
        }
        is DownloadState.Done -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("저장 완료", style = MaterialTheme.typography.titleMedium)
                Text("${state.fileHint} 폴더에 저장했어요.", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onOpen(state.uri) }) { Text("재생") }
                    TextButton(onClick = onDismiss) { Text("확인") }
                }
            }
        }
        is DownloadState.Error -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("다운로드 실패", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Text(state.message, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onStart, enabled = canStart) { Text("다시 시도") }
                    TextButton(onClick = onDismiss) { Text("닫기") }
                }
            }
        }
    }
}

private fun formatDuration(sec: Int): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun readClipboard(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
}

private fun openVideo(context: Context, uri: android.net.Uri) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "video/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }
}
