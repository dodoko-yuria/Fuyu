package dev.fuyu.app.ui.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Информационная панель читалки в строке состояния: слева глава и процент прочитанного, справа заряд батареи и время.
 * Если вверху экрана есть вырез камеры, панель делится на две части и обходит его.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderInfoBar(left: String, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val statusTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val cutout = remember(view, config.orientation, config.screenWidthDp) { topCutout(view) }
    val (battery, _) = rememberBattery()
    val clock = rememberClock()
    val style = MaterialTheme.typography.labelMedium

    val screenW = config.screenWidthDp.dp
    val cutLeft: Dp? = cutout?.let { with(density) { it.left.toDp() } }
    val cutRight: Dp? = cutout?.let { with(density) { it.right.toDp() } }
    // Вырез у самого края (например, в углу): левая часть начинается справа от него, обходить посередине не нужно.
    val nearLeft = cutLeft != null && cutLeft < 80.dp
    val leftStart: Dp = if (nearLeft) cutRight!! + 8.dp else 16.dp
    val leftMax: Dp = when {
        cutLeft == null || nearLeft -> screenW / 2
        else -> (cutLeft - 16.dp - 12.dp).coerceAtLeast(40.dp)
    }
    val rightMax: Dp = when {
        cutRight == null || nearLeft -> screenW / 2
        else -> (screenW - cutRight - 16.dp - 12.dp).coerceAtLeast(40.dp)
    }

    Box(modifier.fillMaxWidth().height(statusTop.coerceAtLeast(28.dp))) {
        ReaderInfoText(left, style,
            Modifier.align(Alignment.CenterStart).padding(start = leftStart).widthIn(max = leftMax))
        Row(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp).widthIn(max = rightMax),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (battery >= 0) {
                BatteryGlyph(battery)
                Spacer(Modifier.width(4.dp))
                ReaderInfoText("$battery%", style)
                Spacer(Modifier.width(10.dp))
            }
            ReaderInfoText(clock, style)
        }
    }
}

/** Paint the outline and fill using the same measured text layout. */
@Composable
private fun ReaderInfoText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    var layout by remember(text, style) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        style = style,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout = it },
        modifier = modifier.drawBehind {
            layout?.let {
                drawText(it, color = Color.Black, drawStyle = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
            }
        },
    )
}

/** The case and charge indicator have separate black outlines. */
@Composable
private fun BatteryGlyph(level: Int) {
    Canvas(Modifier.size(width = 16.dp, height = 10.dp).clearAndSetSemantics { }) {
        val edge = 1.dp.toPx()
        val radius = 2.dp.toPx()
        val bodySize = Size(size.width - 2*edge, size.height - 2*edge)
        val corner = CornerRadius(radius, radius)
        drawRoundRect(Color.Black, Offset(edge, edge), bodySize, corner,
            style = Stroke(width = 2*edge))
        drawRoundRect(Color.White, Offset(edge, edge), bodySize, corner,
            style = Stroke(width = edge))
        val fillWidth = (size.width - 6*edge) * level.coerceIn(0, 100) / 100f
        if (fillWidth > 0f) {
            val indicator = Size(fillWidth, (size.height - 5*edge).coerceAtLeast(edge))
            val position = Offset(3*edge, (size.height - indicator.height)/2)
            val rounding = CornerRadius(edge/2, edge/2)
            drawRoundRect(Color.Black, position, indicator, rounding, style = Stroke(width = 2*edge))
            drawRoundRect(Color.White, position, indicator, rounding)
        }
    }
}

/** Верхний вырез экрана (камера) в пикселях окна или null, если выреза нет. */
private fun topCutout(view: View): android.graphics.Rect? {
    if (Build.VERSION.SDK_INT < 28) return null
    val cutout = view.rootWindowInsets?.displayCutout ?: return null
    return cutout.boundingRects.firstOrNull { it.top <= 1 }
}

private fun readBattery(intent: Intent?): Pair<Int, Boolean> {
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
    return pct to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
}

/** Заряд батареи в процентах (-1, если неизвестен) и идёт ли зарядка; обновляется по системным событиям. */
@Composable
private fun rememberBattery(): Pair<Int, Boolean> {
    val ctx = LocalContext.current
    var state by remember { mutableStateOf(readBattery(ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))) }
    DisposableEffect(ctx) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { state = readBattery(i) }
        }
        ContextCompat.registerReceiver(ctx, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }
    return state
}

/** Текущее время ЧЧ:ММ; обновляется каждые 15 секунд, пока панель на экране. */
@Composable
private fun rememberClock(): String {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var now by remember { mutableStateOf(fmt.format(Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            now = fmt.format(Date())
            delay(15_000)
        }
    }
    return now
}
