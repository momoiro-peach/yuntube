package com.yuntube.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(items: List<HistoryItem>, listState: LazyListState, onRemove: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingRemove by remember { mutableStateOf<HistoryItem?>(null) }
    // Item waiting on Android's "allow YunTube to delete this file?" prompt.
    var awaitingConsent by rememberSaveable { mutableStateOf<String?>(null) }

    fun handle(item: HistoryItem, result: DeleteResult, launch: (IntentSender) -> Unit) {
        when (result) {
            DeleteResult.Deleted -> {
                onRemove(item.id)
                Toast.makeText(context, "삭제했어요", Toast.LENGTH_SHORT).show()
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
        OneDialog(
            title = "삭제할까요?",
            message = "\"${item.title}\"\n\n휴대폰에 저장된 파일까지 지우면 되돌릴 수 없어요. " +
                "'목록에서만'을 고르면 파일은 그대로 남아요.",
            actions = listOf(
                DialogAction("취소") { pendingRemove = null },
                DialogAction("목록에서만") { onRemove(item.id); pendingRemove = null },
                DialogAction("삭제", color = MaterialTheme.colorScheme.error) { pendingRemove = null; deleteFile(item) },
            ),
            onDismiss = { pendingRemove = null },
        )
    }

    val videos = items.count { !it.isAudio }
    val audios = items.size - videos
    val header = listOfNotNull(
        "보관함",
        videos.takeIf { it > 0 }?.let { "영상 ${it}개" },
        audios.takeIf { it > 0 }?.let { "음원 ${it}개" },
    ).joinToString(" · ")
    val dateFormat = remember { SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA) }

    OneUiPage(header = header, spacing = 0.dp, state = listState) {
        if (items.isEmpty()) {
            item(key = "empty") {
                RoundCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Outlined.VideoLibrary,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "아직 받은 파일이 없어요",
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            itemsIndexed(items, key = { _, it -> it.id }) { i, item ->
                HistoryRow(
                    item = item,
                    date = dateFormat.format(Date(item.savedAt)),
                    first = i == 0,
                    last = i == items.lastIndex,
                    onClick = { openMedia(context, Uri.parse(item.uri), item.isAudio) },
                    onDelete = { pendingRemove = item },
                )
            }
        }
    }
}

/** A row of a One UI grouped list: only the first and last rows have rounded corners. */
@Composable
private fun HistoryRow(
    item: HistoryItem,
    date: String,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val top = if (first) 26.dp else 0.dp
    val bottom = if (last) 26.dp else 0.dp
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClick)
                    .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(112.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    if (item.thumbnail != null) {
                        AsyncImage(
                            model = item.thumbnail,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (item.isAudio) {
                        Icon(
                            Icons.Filled.MusicNote,
                            contentDescription = null,
                            tint = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp)
                                .size(22.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                                .padding(3.dp),
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        listOf(item.quality, date).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onClick) {
                    Icon(
                        Icons.Filled.PlayCircle,
                        contentDescription = if (item.isAudio) "재생" else "영상 재생",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp),
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.Delete, contentDescription = "삭제", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!last) {
                HorizontalDivider(
                    Modifier.padding(start = 142.dp, end = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }
    }
}

/**
 * Plays a saved file in a video (or music) player app. With more than one player installed the
 * system chooser is always shown, even if the user once picked a default player.
 */
fun openMedia(context: Context, uri: Uri, audio: Boolean) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, if (audio) "audio/*" else "video/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val players = context.packageManager.queryIntentActivities(intent, 0).size
    if (players == 0) {
        Toast.makeText(context, "재생할 수 있는 앱이 없어요", Toast.LENGTH_SHORT).show()
        return
    }
    val launch = if (players > 1) {
        // createChooser carries the read grant over to the app the user picks.
        Intent.createChooser(intent, if (audio) "음원 재생할 앱" else "영상 재생할 앱")
    } else {
        intent
    }
    runCatching { context.startActivity(launch) }.onFailure {
        Toast.makeText(context, "파일을 열 수 없어요. 지워졌을 수 있어요.", Toast.LENGTH_SHORT).show()
    }
}
