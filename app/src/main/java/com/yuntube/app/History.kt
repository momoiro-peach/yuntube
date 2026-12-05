package com.yuntube.app

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HistoryItem(
    val id: String,
    val title: String,
    val thumbnail: String?,
    /** content:// Uri of the saved video. */
    val uri: String,
    val quality: String,
    val sourceUrl: String,
    val savedAt: Long,
) {
    val isAudio: Boolean get() = quality == Quality.MP3.label
}

/** Saved-videos list, newest first, persisted as a small JSON file in app storage. */
object HistoryStore {
    private const val TAG = "YunHistory"
    private lateinit var file: File
    private val _items = MutableStateFlow<List<HistoryItem>>(emptyList())
    val items: StateFlow<List<HistoryItem>> = _items

    fun init(context: Context) {
        file = File(context.filesDir, "history.json")
        _items.value = load()
    }

    @Synchronized
    fun add(item: HistoryItem) {
        _items.value = listOf(item) + _items.value
        save()
    }

    @Synchronized
    fun remove(id: String) {
        _items.value = _items.value.filterNot { it.id == id }
        save()
    }

    private fun load(): List<HistoryItem> = try {
        if (!file.exists()) emptyList()
        else {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                HistoryItem(
                    id = o.getString("id"),
                    title = o.getString("title"),
                    thumbnail = o.optString("thumbnail").ifEmpty { null },
                    uri = o.getString("uri"),
                    quality = o.optString("quality"),
                    sourceUrl = o.optString("sourceUrl"),
                    savedAt = o.getLong("savedAt"),
                )
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "history unreadable, starting empty", e)
        emptyList()
    }

    private fun save() {
        val arr = JSONArray()
        _items.value.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("title", it.title)
                    .put("thumbnail", it.thumbnail ?: "")
                    .put("uri", it.uri)
                    .put("quality", it.quality)
                    .put("sourceUrl", it.sourceUrl)
                    .put("savedAt", it.savedAt),
            )
        }
        // Write-then-rename so a crash mid-write never corrupts the list.
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }
}
