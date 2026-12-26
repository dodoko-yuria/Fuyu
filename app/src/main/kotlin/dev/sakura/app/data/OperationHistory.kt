package dev.sakura.app.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class CompletedOperation(val key: String, val translated: Boolean, val time: Long)

/** A journal of successful writes, not an inventory of files. Clearing it never removes content. */
class OperationHistory(context: Context) {
    private val file = RepositorySnapshot(File(context.filesDir, "operation_history.json"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    private val writer = ConflatedSnapshotWriter(scope, { _entries.value }) { snapshot ->
        val arr = JSONArray()
        snapshot.values.forEach { entry -> arr.put(JSONObject().put("key", entry.key).put("translated", entry.translated).put("time", entry.time)) }
        file.write(arr.toString())
    }


    internal suspend fun flush() = writer.flush()
    private fun id(key: String, translated: Boolean) = (if (translated) "t:" else "d:") + key
    private fun load(): Map<String, CompletedOperation> = file.read(emptyMap()) { text ->
        val arr = JSONArray(text)
        (0 until arr.length()).map { i -> arr.getJSONObject(i).let { CompletedOperation(it.getString("key"), it.optBoolean("translated"), it.getLong("time")) } }
            .associateBy { id(it.key, it.translated) }
    }

    fun record(key: String, translated: Boolean) {
        val entry = CompletedOperation(key, translated, System.currentTimeMillis())
        _entries.updateRepository { it + (id(key, translated) to entry) }
        writer.request()
    }
    internal fun forgetChapters(keys: Set<String>) {
        if (keys.isEmpty()) return
        _entries.updateRepository { entries -> entries.filterValues { it.key !in keys } }
        writer.request()
    }

    internal fun forgetNovel(key: String) {
        _entries.updateRepository { entries -> entries.filterValues { !it.key.startsWith("$key|") } }
        writer.request()
    }
    fun clear() { _entries.updateRepository { emptyMap() }; writer.request() }
}
