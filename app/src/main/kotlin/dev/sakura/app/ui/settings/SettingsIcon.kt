package dev.sakura.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** Decorative settings icons use the theme and leave interaction/accessibility to the original row. */
@Composable
internal fun SettingsIcon(icon: ImageVector, enabled: Boolean = true) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp),
        tint = if (enabled) color else color.copy(alpha = 0.38f))
}

@Composable
internal fun SettingsLabel(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SettingsIcon(icon, enabled)
        content()
    }
}
