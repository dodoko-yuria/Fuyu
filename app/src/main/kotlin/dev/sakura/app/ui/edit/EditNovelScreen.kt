package dev.sakura.app.ui.edit

import dev.sakura.app.ui.SakuraTonalButton

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.sakura.plugin.NovelStatus
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.coverModel
import org.koin.androidx.compose.koinViewModel

/** «Изменить»: своя обложка, название, автор, описание, статус и жанры. Влияет только на отображение в приложении. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditNovelScreen(onClose: () -> Unit, vm: EditViewModel = koinViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.pickCover(uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(uiText(R.string.ui_236)) },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, uiText(R.string.ui_131)) } },
                actions = {
                    Button(
                        onClick = { vm.save(onClose) },
                        enabled = s.loaded && !s.importing && !s.saving,
                        modifier = Modifier.padding(end = 8.dp),
                    ) { Text(uiText(R.string.ui_233)) }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (s.importing || s.saving) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CoverImage(
                    model = coverModel(s.coverFile, s.originalCover, s.imageHeaders),
                    modifier = Modifier
                        .width(120.dp)
                        .height(180.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(uiText(R.string.ui_237), style = MaterialTheme.typography.titleSmall)
                    ActionRow(Icons.Default.Add, uiText(R.string.ui_238), enabled = !s.importing && !s.saving) {
                        picker.launch("image/*")
                    }
                    ActionRow(Icons.Default.Refresh, uiText(R.string.ui_239), enabled = s.coverFile != null && !s.importing && !s.saving) {
                        vm.useDefaultCover()
                    }
                }
            }
            OutlinedTextField(
                value = s.title,
                enabled = !s.saving,
                onValueChange = vm::setTitle,
                label = { Text(uiText(R.string.ui_240)) },
                trailingIcon = {
                    IconButton(onClick = vm::resetTitle, enabled = !s.saving && s.title != s.originalTitle) {
                        Icon(Icons.Default.Refresh, uiText(R.string.ui_241))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = s.author,
                enabled = !s.saving,
                onValueChange = vm::setAuthor,
                label = { Text(uiText(R.string.ui_242)) },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = vm::resetAuthor, enabled = !s.saving && s.author != s.originalAuthor) {
                        Icon(Icons.Default.Refresh, uiText(R.string.ui_243))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = s.summary,
                enabled = !s.saving,
                onValueChange = vm::setSummary,
                label = { Text(uiText(R.string.ui_244)) },
                minLines = 3,
                maxLines = 10,
                trailingIcon = {
                    IconButton(onClick = vm::resetSummary, enabled = !s.saving && s.summary != s.originalSummary) {
                        Icon(Icons.Default.Refresh, uiText(R.string.ui_245))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(uiText(R.string.ui_246), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = vm::resetStatus, enabled = !s.saving && s.status != s.originalStatus) {
                        Icon(Icons.Default.Refresh, uiText(R.string.ui_247))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovelStatus.entries.forEach { st ->
                        FilterChip(enabled = !s.saving, selected = s.status == st, onClick = { vm.setStatus(st) }, label = { Text(statusLabel(st)) })
                    }
                }
            }
            OutlinedTextField(
                value = s.genres,
                enabled = !s.saving,
                onValueChange = vm::setGenres,
                label = { Text(uiText(R.string.ui_248)) },
                minLines = 2,
                maxLines = 6,
                trailingIcon = {
                    IconButton(onClick = vm::resetGenres, enabled = !s.saving && s.genres != s.originalGenres) {
                        Icon(Icons.Default.Refresh, uiText(R.string.ui_249))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            SakuraTonalButton(onClick = vm::resetAll, enabled = s.changed && !s.importing && !s.saving, modifier = Modifier.fillMaxWidth()) {
                Text(uiText(R.string.ui_250))
            }
            Text(
                uiText(R.string.ui_251),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private fun statusLabel(s: NovelStatus): String = when (s) {
    NovelStatus.Unknown -> uiText(R.string.ui_252)
    NovelStatus.Ongoing -> uiText(R.string.ui_253)
    NovelStatus.Completed -> uiText(R.string.ui_254)
    NovelStatus.Licensed -> uiText(R.string.ui_255)
    NovelStatus.PublishingFinished -> uiText(R.string.ui_256)
    NovelStatus.Cancelled -> uiText(R.string.ui_257)
    NovelStatus.OnHiatus -> uiText(R.string.ui_258)
    NovelStatus.Inactive -> uiText(R.string.ui_259)
}

@Composable
private fun ActionRow(icon: ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}
