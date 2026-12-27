// SPDX-License-Identifier: GPL-3.0-only
// Based on Sakura settings/StorageUsage.kt at 708ecdff.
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
internal fun StorageUsageSummary(downloads: List<MangaDownload>, folder: String?, cache: Long?) {
    val context = LocalContext.current
    val available by produceState<Long?>(null, folder, downloads) {
        value = withContext(Dispatchers.IO) { availableBytes(context, folder) }
    }
    val downloaded = downloads.sumOf { it.bytes.coerceAtLeast(0) }
    val colors = listOf(MaterialTheme.colorScheme.primary, Color(0xFFD4A25B), MaterialTheme.colorScheme.surfaceVariant)
    val sameVolume = downloads.all { it.externalFolder == folder }
    val values = listOf(downloaded, cache, available)
    val chart = if (folder == null) values else listOf(downloaded, null, available)
    val weights = chart.map { (it ?: 0L).coerceAtLeast(0).toDouble() }
    val total = weights.sum()
    val fractions = weights.map { if (it > 0 && total > 0) (it / total).coerceAtLeast(0.035) else 0.0 }
    val sum = fractions.sum()
    val ends = fractions.runningFold(0.0) { a, b -> a + if (sum > 0) b / sum else 0.0 }.drop(1)
    SectionTitle(uiText(R.string.reading_storage_usage))
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (sameVolume && available != null) {
            Canvas(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(50))) {
                drawRoundRect(colors.last(), cornerRadius = CornerRadius(size.height / 2))
                for (index in chart.lastIndex - 1 downTo 0) {
                    if ((chart[index] ?: 0) <= 0) continue
                    val width = (ends[index] * size.width).toFloat().coerceIn(0f, size.width)
                    drawRoundRect(colors[index], size = Size(width, size.height), cornerRadius = CornerRadius(minOf(width, size.height) / 2))
                }
            }
        }
        listOf(R.string.fuyu_downloaded, R.string.fuyu_cache, R.string.reading_storage_free).forEachIndexed { index, label ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (sameVolume && available != null && (folder == null || index != 1))
                    Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(colors[index]))
                val amount = values[index]?.let { Formatter.formatFileSize(context, it) } ?: uiText(R.string.reading_storage_unknown)
                Text("$amount — ${uiText(label)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (folder != null || !sameVolume) Text(uiText(R.string.reading_storage_internal_cache),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
