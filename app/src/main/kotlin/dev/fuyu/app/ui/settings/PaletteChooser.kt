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
    ThemePalette.TOTORO -> R.string.palette_totoro
    ThemePalette.DYNAMIC -> R.string.palette_dynamic
    ThemePalette.EXPRESSIVE -> R.string.palette_expressive
    ThemePalette.MIKU -> R.string.palette_miku
    ThemePalette.FROST_NIGHT -> R.string.palette_frost_night
    ThemePalette.CHRISTMAS -> R.string.palette_christmas
    ThemePalette.AURORA -> R.string.palette_aurora
    ThemePalette.CUSTOM -> R.string.ui_412
}

@Composable
internal fun PaletteChooser(selected: ThemePalette, onSelect: (ThemePalette) -> Unit) {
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
                PaletteCard(palette, selected == palette) { onSelect(palette) }
            }
        }
        if (selected == ThemePalette.DYNAMIC && Build.VERSION.SDK_INT < 31) {
            Text(uiText(R.string.ui_411), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PaletteCard(palette: ThemePalette, selected: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val current = MaterialTheme.colorScheme
    val dark = current.background.luminance() < 0.4f
    val dynamic = if (palette == ThemePalette.DYNAMIC && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else null
    val accent = dynamic?.primary ?: palette.accent?.let { Color(it) } ?: current.primary
    val container = dynamic?.primaryContainer ?: palette.container?.let { Color(it) } ?: current.primaryContainer
    val background = if (dark) lerp(container, Color.Black, 0.32f) else lerp(container, Color.White, 0.84f)
    val ink = if (dark) Color(0xFFE7EEFF) else Color(0xFF20232A)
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
