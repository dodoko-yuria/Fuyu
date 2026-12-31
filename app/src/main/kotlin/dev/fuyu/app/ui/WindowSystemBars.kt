package dev.fuyu.app.ui

import android.os.Build
import android.view.Window
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

@Suppress("DEPRECATION")
@Composable
internal fun ApplyWindowSystemBars(
    window: Window?,
    navigationBackground: Color,
    statusBackground: Color = navigationBackground,
) {
    SideEffect {
        if (window != null) {
            // Let the screen or dialog supply the background, including in three-button mode.
            if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            if (Build.VERSION.SDK_INT < 35) window.navigationBarColor = android.graphics.Color.TRANSPARENT
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightNavigationBars = navigationBackground.luminance() > 0.5f
                isAppearanceLightStatusBars = statusBackground.luminance() > 0.5f
            }
        }
    }
}

@Composable
internal fun ApplyDialogSystemBars(
    navigationBackground: Color = MaterialTheme.colorScheme.background,
    statusBackground: Color = navigationBackground,
) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    ApplyWindowSystemBars(window, navigationBackground, statusBackground)
}

@Composable
internal fun FuyuDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    systemBarBackground: Color = MaterialTheme.colorScheme.background,
    content: @Composable () -> Unit,
) {
    SuppressWinterDecoration()
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        ApplyDialogSystemBars(systemBarBackground)
        content()
    }
}

/** Common modal width. Full-screen editors and bottom sheets are intentionally separate. */
@Composable
internal fun fuyuModalWidth(): Dp = (LocalConfiguration.current.screenWidthDp.dp - 48.dp).coerceIn(0.dp, 320.dp)

@Composable
internal fun FuyuAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    SuppressWinterDecoration()
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = Modifier.width(fuyuModalWidth()),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        confirmButton = {
            ApplyDialogSystemBars()
            confirmButton()
        },
        dismissButton = dismissButton,
        title = title,
        text = text,
    )
}


@Composable
internal fun FuyuDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    preserveWinterTitle: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    if (expanded) SuppressWinterDecoration(if (preserveWinterTitle) WinterBlock.SNOW_ONLY else WinterBlock.ALL)
    androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, content = content)
}
