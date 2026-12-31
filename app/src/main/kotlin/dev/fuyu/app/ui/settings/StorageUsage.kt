// SPDX-License-Identifier: GPL-3.0-only
// Based on Sakura settings/StorageUsage.kt at 871b0e46.
package dev.fuyu.app.ui.settings

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaDownload
import dev.fuyu.app.ui.settingsAnchor
import dev.fuyu.app.ui.SectionTitle
import dev.fuyu.app.uiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun availableBytes(context: Context, folder: String?): Long? = runCatching {
    if (folder == null) StatFs(context.filesDir.path).availableBytes
    else {
        val uri = Uri.parse(folder)
        if (uri.authority != "com.android.externalstorage.documents" || Build.VERSION.SDK_INT < 30) null
        else {
            val id = DocumentsContract.getTreeDocumentId(uri).substringBefore(':')
            val manager = context.getSystemService(StorageManager::class.java)
            val volume = manager?.storageVolumes?.firstOrNull { if (id == "primary") it.isPrimary else it.uuid.equals(id, true) }
            volume?.directory?.let { StatFs(it.path).availableBytes }
        }
    }
}.getOrNull()

@Composable
internal fun StorageUsageSummary(downloads: List<MangaDownload>, folder: String?,
    cache: dev.fuyu.app.manga.MangaRepository.CacheUsage?) {
    val context = LocalContext.current
    val available by produceState<Long?>(null, folder, downloads) {
        value = withContext(Dispatchers.IO) { availableBytes(context, folder) }
    }
    fun inFolder(item: MangaDownload): Boolean = if (folder == null) item.externalFolder == null else
        item.externalFolder?.let { raw -> runCatching {
            val a = Uri.parse(raw); val b = Uri.parse(folder)
            a.authority == b.authority && DocumentsContract.getTreeDocumentId(a) == DocumentsContract.getTreeDocumentId(b)
        }.getOrDefault(false) } == true
    val downloaded = downloads.filter(::inFolder).sumOf { it.bytes.coerceAtLeast(0) }
    val cacheOnVolume = folder == null || runCatching {
        val uri = Uri.parse(folder)
        uri.authority == "com.android.externalstorage.documents" && DocumentsContract.getTreeDocumentId(uri).substringBefore(':') == "primary"
    }.getOrDefault(false)
    val values = listOf(downloaded, cache?.pages?.takeIf { cacheOnVolume }, cache?.other?.takeIf { cacheOnVolume }, available)
    val colors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.surfaceVariant)
    val labels = listOf(R.string.fuyu_downloaded, R.string.port_page_cache, R.string.port_other_cache, R.string.reading_storage_free)
    val total = values.mapNotNull { it }.sum().toDouble()
    SectionTitle(uiText(R.string.reading_storage_usage))
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (available != null && cache != null && total > 0) {
            Canvas(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(50))) {
                var left = 0f
                values.forEachIndexed { index, value ->
                    val width = (size.width * (value ?: 0L) / total).toFloat().coerceIn(0f, size.width - left)
                    drawRect(colors[index], topLeft = androidx.compose.ui.geometry.Offset(left, 0f), size = Size(width, size.height))
                    left += width
                }
            }
        }
        labels.forEachIndexed { index, label ->
            Row(Modifier.settingsAnchor(label), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (available != null && cache != null && (cacheOnVolume || index !in 1..2))
                    Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(colors[index]))
                val actual = when (index) { 1 -> cache?.pages; 2 -> cache?.other; else -> values[index] }
                val amount = actual?.let { Formatter.formatFileSize(context, it) } ?: uiText(R.string.reading_storage_unknown)
                Text("$amount — ${uiText(label)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (!cacheOnVolume || downloads.any { !inFolder(it) }) Text(uiText(R.string.reading_storage_internal_cache),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
