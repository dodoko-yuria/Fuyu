// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.data.ThemePalette
import dev.fuyu.app.ui.settingsAnchor
import dev.fuyu.app.uiText

private val ThemePalette.label: Int get() = when (this) {
    ThemePalette.DYNAMIC -> R.string.palette_dynamic
    ThemePalette.BLUE -> R.string.palette_blue
    ThemePalette.RED -> R.string.palette_red
    ThemePalette.ORANGE -> R.string.palette_orange
    ThemePalette.YELLOW -> R.string.palette_yellow
    ThemePalette.GREEN -> R.string.palette_green
    ThemePalette.TEAL -> R.string.palette_teal
    ThemePalette.PURPLE -> R.string.palette_purple
    ThemePalette.PINK -> R.string.palette_pink
    ThemePalette.CUSTOM -> R.string.ui_412
}

@Composable
internal fun PaletteChooser(selected: ThemePalette, customAccent: Int, onSelect: (ThemePalette) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(selected) {
        val index = ThemePalette.cards.indexOf(selected)
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }
    Column(Modifier.fillMaxWidth().settingsAnchor(R.string.palette_title).padding(vertical = 8.dp)) {
        Text(uiText(R.string.palette_title), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        LazyRow(state = list, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(ThemePalette.cards, key = { it.id }) { palette ->
                PaletteCard(palette, customAccent, selected == palette) { onSelect(palette) }
            }
        }
        if (selected == ThemePalette.DYNAMIC && Build.VERSION.SDK_INT < 31) {
            Text(uiText(R.string.ui_411), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PaletteCard(palette: ThemePalette, customAccent: Int, selected: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val current = MaterialTheme.colorScheme
    val dark = current.background.luminance() < 0.4f
    val amoled = current.background == Color.Black
    val scheme = dev.fuyu.app.ui.paletteColorScheme(ctx, palette, customAccent, dark, amoled)
    val accent = scheme.primary
    val background = scheme.primaryContainer
    val ink = scheme.onPrimaryContainer
    val label = uiText(palette.label)
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.width(112.dp).clip(shape).border(if (selected) 2.dp else 1.dp,
            if (selected) current.primary else current.outlineVariant, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
    ) {
        Box(Modifier.fillMaxWidth().height(76.dp).background(background).padding(10.dp).clearAndSetSemantics {}) {
            Text("Abc", color = ink, style = MaterialTheme.typography.titleLarge)
            Column(Modifier.align(Alignment.BottomStart), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(42.dp, 3.dp).background(ink.copy(alpha = .65f), CircleShape))
                Box(Modifier.size(28.dp, 3.dp).background(ink.copy(alpha = .45f), CircleShape))
            }
            Box(Modifier.align(Alignment.BottomEnd).size(16.dp).background(accent, CircleShape))
            if (selected) Box(Modifier.align(Alignment.TopEnd).size(20.dp).background(current.primary, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = current.onPrimary)
            }
        }
        Text(label, Modifier.padding(horizontal = 6.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
