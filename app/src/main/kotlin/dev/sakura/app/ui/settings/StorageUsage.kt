package dev.sakura.app.ui.settings

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sakura.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private data class StorageSpace(val pageCache: Long, val otherCache: Long, val available: Long?)

private fun folderAvailable(context: Context, folder: String?): Long? = runCatching {
    if (folder == null) {
        StatFs(context.filesDir.path).availableBytes
    } else {
        val uri = Uri.parse(folder)
        if (uri.authority != "com.android.externalstorage.documents" || Build.VERSION.SDK_INT < 30) null
        else {
            val id = DocumentsContract.getTreeDocumentId(uri).substringBefore(':')
            val manager = context.getSystemService(StorageManager::class.java)
            val volume = manager?.storageVolumes?.firstOrNull {
                if (id == "primary") it.isPrimary else it.uuid.equals(id, ignoreCase = true)
            }
            volume?.directory?.let { StatFs(it.path).availableBytes }
        }
    }
}.getOrNull()

private fun directoryBytes(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

@Composable
internal fun StorageUsageSummary(items: List<DownloadedNovel>?, folder: String?, revision: Any) {
    val context = LocalContext.current
    // One IO pass per inventory revision, including explicit cache clearing/refresh.
    val space by androidx.compose.runtime.key(context, folder) {
        produceState<StorageSpace?>(null, revision, items) {
        value = withContext(Dispatchers.IO) {
            StorageSpace(
                directoryBytes(File(context.filesDir, "novel_cache")),
                directoryBytes(context.cacheDir),
                folderAvailable(context, folder),
            )
        }
        }
    }
    SectionTitle(stringResource(R.string.storage_usage))
    if (items == null || space == null) {
        CircularProgressIndicator(Modifier.padding(16.dp))
        return
    }
    val current = space ?: return
    val used = remember(items) {
        var text = 0L
        var translated = 0L
        var images = 0L
        items.forEach { item ->
            text += item.textBytes
            translated += item.translationBytes
            images += item.imageBytes
        }
        listOf(text, translated, images)
    }
    val values = used + listOf(current.pageCache, current.otherCache, current.available)
    val labels = listOf(
        R.string.storage_original_bytes, R.string.storage_translation_bytes, R.string.storage_image_bytes,
        R.string.storage_page_cache_bytes, R.string.storage_cache_bytes, R.string.storage_free_bytes,
    )
    val colors = listOf(
        MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary, Color(0xFF5DBD73),
        Color(0xFFCF6D62), Color(0xFFD4A25B), MaterialTheme.colorScheme.surfaceVariant,
    )
    // Internal cache is listed but not mixed into the chart of a separately selected SAF folder.
    val chartBytes = if (folder == null) values else used + listOf(0L, 0L, current.available)
    val chart = remember(chartBytes) {
        val total = chartBytes.sumOf { it?.coerceAtLeast(0L)?.toDouble() ?: 0.0 }
        val fractions = chartBytes.map { if (total > 0) (it ?: 0L).coerceAtLeast(0L) / total else 0.0 }
        val weights = fractions.map { if (it > 0) it.coerceAtLeast(0.035) else 0.0 }
        val weightSum = weights.sum()
        val ends = weights.runningFold(0.0) { acc, weight -> acc + if (weightSum > 0) weight / weightSum else 0.0 }.drop(1)
        ends to fractions.any { it > 0.0 && it < 0.035 }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current.available != null) {
            Canvas(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(50))) {
                drawRoundRect(colors.last(), cornerRadius = CornerRadius(size.height / 2))
                // Draw cumulative rounded segments back-to-front to match the reference.
                for (index in chartBytes.lastIndex - 1 downTo 0) {
                    if ((chartBytes[index] ?: 0L) <= 0L) continue
                    val w = (chart.first[index] * size.width).toFloat().coerceIn(0f, size.width)
                    drawRoundRect(colors[index], size = Size(w, size.height),
                        cornerRadius = CornerRadius(minOf(w, size.height) / 2))
                }
            }
        }
        labels.forEachIndexed { index, label ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(colors[index]))
                val amount = values[index]?.let(::formatBytes) ?: stringResource(R.string.storage_unknown)
                Text("$amount — " + stringResource(label), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (current.available != null && chart.second) Text(
            stringResource(R.string.storage_min_segment_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (folder != null) Text(
            stringResource(R.string.storage_cache_internal_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
