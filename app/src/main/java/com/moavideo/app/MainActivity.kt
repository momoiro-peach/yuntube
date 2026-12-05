package com.moavideo.app

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { MoaTheme { MainScreen(vm) } }
        // Only on a fresh start: after rotation the same share intent must not start again.
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        vm.onShared(text)?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
    }
}

private val Brand = Color(0xFFE8505B)

@Composable
private fun MoaTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) darkColorScheme(primary = Brand) else lightColorScheme(primary = Brand)
    MaterialTheme(colorScheme = scheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(vm: MainViewModel) {
    val history by vm.history.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // A shared link always lands on the download tab, where it starts.
    LaunchedEffect(ui.autoStart) { if (ui.autoStart) tab = 0 }

    Scaffold(topBar = { TopAppBar(title = { Text("MoaVideo", fontWeight = FontWeight.Bold) }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("다운로드") })
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text(if (history.isEmpty()) "보관함" else "보관함 ${history.size}") },
                )
            }
            when (tab) {
                0 -> DownloadTab(vm, onShowLibrary = { tab = 1 })
                else -> LibraryTab(history, onRemove = vm::removeFromHistory)
            }
        }
    }
}

@Composable
private fun DownloadTab(vm: MainViewModel, onShowLibrary: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val engine by vm.engine.collectAsStateWithLifecycle()
    val download by vm.download.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var askMobileData by remember { mutableStateOf(false) }

    // Last gate before starting: warn when on cellular data.
    fun startAfterNetworkCheck() {
        if (Network.isOnMobileData(context)) askMobileData = true else vm.startDownload()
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
            vm.fetchInfo()
            onDownloadClick()
        }
    }

    if (askMobileData) {
        MobileDataDialog(
            onUseWifi = {
                askMobileData = false
                runCatching { context.startActivity(Network.wifiSettingsIntent()) }
            },
            onProceed = {
                askMobileData = false
                vm.startDownload()
            },
            onDismiss = { askMobileData = false },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        EngineBanner(engine)

        val running = download is DownloadState.Running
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
            state = download,
            canStart = ready && ui.url.isNotBlank(),
            onStart = ::onDownloadClick,
            onCancel = vm::cancelDownload,
            onDismiss = vm::dismissResult,
            onOpen = { uri -> openVideo(context, uri) },
            onShowLibrary = onShowLibrary,
        )

        Spacer(Modifier.height(8.dp))
        Text(
            "본인이 권리를 가졌거나 다운로드가 허용된 영상만 받아 주세요.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MobileDataDialog(onUseWifi: () -> Unit, onProceed: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.SignalCellularAlt, contentDescription = null) },
        title = { Text("모바일 데이터 사용 중") },
        text = {
            Text(
                "지금 모바일 데이터(또는 데이터 요금이 나가는 네트워크)에 연결되어 있어요. " +
                    "1080p 영상은 10분에 수백 MB가 될 수 있어 데이터 요금이 나올 수 있습니다.\n\n" +
                    "Wi-Fi에 연결한 뒤 다시 다운로드를 눌러 주세요.",
            )
        },
        confirmButton = { Button(onClick = onUseWifi) { Text("Wi-Fi 연결하기") } },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("취소") }
                TextButton(onClick = onProceed) { Text("그래도 받기") }
            }
        },
    )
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
    onOpen: (Uri) -> Unit,
    onShowLibrary: () -> Unit,
) {
    when (state) {
        DownloadState.Idle -> Button(onClick = onStart, enabled = canStart, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(Icons.Filled.Download, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("다운로드")
        }
        is DownloadState.Running -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.title?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LinearProgressIndicator(
                progress = { (state.percent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            val detail = listOfNotNull(
                "${state.percent.toInt()}%",
                state.speed,
                state.etaSec.takeIf { it > 0 }?.let { "${formatDuration(it.toInt())} 남음" },
            ).joinToString(" · ")
            Text("${state.phase} $detail", style = MaterialTheme.typography.bodyMedium)
            Text(
                "홈 화면으로 나가도 알림창에서 진행 상황을 볼 수 있어요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("취소") }
        }
        is DownloadState.Done -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("저장 완료", style = MaterialTheme.typography.titleMedium)
                Text(state.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "Movies/MoaVideo 폴더에 저장했어요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onOpen(state.uri) }) { Text("재생") }
                    OutlinedButton(onClick = { onDismiss(); onShowLibrary() }) { Text("보관함") }
                    TextButton(onClick = onDismiss) { Text("확인") }
                }
            }
        }
        is DownloadState.Error -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("다운로드 실패", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Text(state.message, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onDismiss(); onStart() }, enabled = canStart) { Text("다시 시도") }
                    TextButton(onClick = onDismiss) { Text("닫기") }
                }
            }
        }
    }
}

@Composable
private fun LibraryTab(items: List<HistoryItem>, onRemove: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingRemove by remember { mutableStateOf<HistoryItem?>(null) }
    // Item waiting on Android's "allow MoaVideo to delete this video?" prompt.
    var awaitingConsent by rememberSaveable { mutableStateOf<String?>(null) }

    fun handle(item: HistoryItem, result: DeleteResult, launch: (IntentSender) -> Unit) {
        when (result) {
            DeleteResult.Deleted -> {
                onRemove(item.id)
                Toast.makeText(context, "영상을 삭제했어요", Toast.LENGTH_SHORT).show()
            }
            is DeleteResult.NeedsConsent -> {
                awaitingConsent = item.id
                launch(result.sender)
            }
            is DeleteResult.Failed -> Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
        }
    }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { res ->
        val item = items.firstOrNull { it.id == awaitingConsent }
        awaitingConsent = null
        if (item == null || res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) { VideoFiles.afterConsent(context, item.uri) }
            // A second prompt would mean the consent did not take; report instead of looping.
            handle(item, if (result is DeleteResult.NeedsConsent) DeleteResult.Failed("파일을 지울 수 없어요") else result) {}
        }
    }

    fun deleteFile(item: HistoryItem) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { VideoFiles.delete(context, item.uri) }
            handle(item, result) { consentLauncher.launch(IntentSenderRequest.Builder(it).build()) }
        }
    }

    pendingRemove?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            icon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
            title = { Text("영상을 삭제할까요?") },
            text = {
                Text(
                    "\"${item.title}\"\n\n휴대폰에 저장된 영상 파일까지 지우면 되돌릴 수 없어요. " +
                        "목록에서만 지우면 파일은 갤러리에 그대로 남아요.",
                )
            },
            confirmButton = {
                Button(
                    onClick = { pendingRemove = null; deleteFile(item) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("파일까지 삭제") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingRemove = null }) { Text("취소") }
                    TextButton(onClick = { onRemove(item.id); pendingRemove = null }) { Text("목록에서만") }
                }
            },
        )
    }

    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    Icons.Outlined.VideoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "아직 받은 영상이 없어요.\n다운로드한 영상이 여기에 모여요.",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    val dateFormat = remember { SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(items, key = { it.id }) { item ->
            HistoryRow(
                item = item,
                date = dateFormat.format(Date(item.savedAt)),
                onClick = { openVideo(context, Uri.parse(item.uri)) },
                onRemove = { pendingRemove = item },
            )
            HorizontalDivider(Modifier.padding(start = 156.dp))
        }
    }
}

@Composable
private fun HistoryRow(item: HistoryItem, date: String, onClick: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.width(128.dp).aspectRatio(16f / 9f),
        ) {
            if (item.thumbnail != null) {
                AsyncImage(model = item.thumbnail, contentDescription = null, contentScale = ContentScale.Crop)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(item.quality, date).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Outlined.Delete, contentDescription = "삭제", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun readClipboard(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
}

private fun openVideo(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "video/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "영상을 열 수 없어요. 파일이 지워졌을 수 있어요.", Toast.LENGTH_SHORT).show()
    }
}
