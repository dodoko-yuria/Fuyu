// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.graphics.Paint
import android.graphics.Rect as AndroidRect
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.fuyu.app.data.ThemePalette

private class WinterBlockers {
    val blockers = mutableStateMapOf<Any, WinterBlock>()
}
private val LocalWinterVisibility = staticCompositionLocalOf<WinterBlockers?> { null }
private val LocalWinterCaps = compositionLocalOf { false }

/** Register only while a modal, browser or input is present. */
@Composable
internal fun SuppressWinterDecoration(block: WinterBlock = WinterBlock.ALL) {
    val visibility = LocalWinterVisibility.current ?: return
    val token = remember { Any() }
    DisposableEffect(visibility, token, block) {
        visibility.blockers[token] = block
        onDispose { visibility.blockers.remove(token) }
    }
}

@Composable
internal fun WinterDecorationHost(palette: ThemePalette, reader: Boolean, visible: Boolean = true, content: @Composable () -> Unit) {
    val visibility = remember { WinterBlockers() }
    val density = LocalDensity.current
    val input = WindowInsets.ime.getBottom(density) > 0
    val decoration = winterVisibility(palette, reader || !visible, visibility.blockers.values, input)
    CompositionLocalProvider(LocalWinterVisibility provides visibility, LocalWinterCaps provides decoration.caps) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (decoration.snow) Snowfall(Modifier.matchParentSize().windowInsetsPadding(WindowInsets.systemBars)
                .padding(bottom = 80.dp))
        }
    }
}

@Composable
private fun systemAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    val resolver = context.contentResolver
    fun read(): Boolean = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f &&
            (android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())
    }.getOrDefault(true)
    var enabled by remember(resolver) { mutableStateOf(read()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { enabled = read() }
        }
        runCatching { resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer) }
        enabled = read()
        onDispose { runCatching { resolver.unregisterContentObserver(observer) } }
    }
    return enabled
}

@Composable
private fun Snowfall(modifier: Modifier) {
    val density = LocalDensity.current.density
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val animate = systemAnimationsEnabled()
    var size by remember { mutableStateOf(IntSize.Zero) }
    val field = remember(size, density) { SnowField(size.width / density, size.height / density) }
    val frame = remember(field) { mutableLongStateOf(0L) }
    LaunchedEffect(field, lifecycle, animate) {
        if (animate) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val clock = SnowClock()
            while (true) withFrameNanos { time ->
                field.advance(clock.step(time))
                frame.longValue++
            }
        }
    }
    val light = androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() > .5f
    val snow = if (light) Color(0xFF5C88BC) else Color(0xFFDCEEFF)
    Canvas(modifier.onSizeChanged { size = it }) {
        frame.longValue
        field.particles.forEach { p ->
            drawCircle(snow.copy(alpha = p.opacity), p.radius * density, Offset(p.x * density, p.y * density))
        }
    }
}

/** A title is decorated only when explicitly used in a top app bar's ordinary title slot. */
@Composable
internal fun WinterBarTitle(text: String, modifier: Modifier = Modifier) {
    if (!LocalWinterCaps.current) {
        Text(text, modifier, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        return
    }
    val style = LocalTextStyle.current
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val typeface = resolver.resolve(style.fontFamily, style.fontWeight ?: FontWeight.Normal,
        style.fontStyle ?: FontStyle.Normal, style.fontSynthesis ?: FontSynthesis.All).value as? Typeface
    val fontSize = with(density) { (if (style.fontSize.isSp) style.fontSize else 22.sp).toPx() }
    var layout by remember(text, style) { mutableStateOf<TextLayoutResult?>(null) }
    val decorated = modifier.drawWithCache {
        val result = layout
        val paths = ArrayList<Path>()
        if (result != null && result.lineCount > 0) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface; textSize = fontSize }
            val bounds = AndroidRect()
            val end = result.getLineEnd(0, visibleEnd = true).coerceAtMost(text.length)
            val limit = if (result.isLineEllipsized(0)) (end - 1).coerceAtLeast(0) else end
            var i = 0
            while (i < limit) {
                val count = 1 + ((i * 7 + 1) % 3)
                val start = i
                var right = 0f
                var top = Float.POSITIVE_INFINITY
                while (i < limit && i - start < count && text[i].isLetter() && text[i] !in "ЙЁйё") {
                    val box = result.getBoundingBox(i)
                    paint.getTextBounds(text, i, i + 1, bounds)
                    if (i == start) right = box.left
                    right = maxOf(right, box.right)
                    top = minOf(top, result.firstBaseline + bounds.top)
                    i++
                }
                if (i > start && top.isFinite()) {
                    val left = result.getBoundingBox(start).left
                    val height = minOf(3.dp.toPx(), top.coerceAtLeast(0f))
                    if (right - left > 3.dp.toPx() && height >= 1.dp.toPx()) {
                        val bottom = top + 1.dp.toPx()
                        val w = right - left
                        paths += Path().apply {
                            moveTo(left, bottom - height * .35f)
                            cubicTo(left + w * .08f, top - height, left + w * .27f, top - height * .9f, left + w * .40f, top - height * .65f)
                            cubicTo(left + w * .62f, top - height * 1.15f, left + w * .85f, top - height * .85f, right, bottom - height * .3f)
                            quadraticTo(right + 1.dp.toPx(), bottom, right - w * .12f, bottom)
                            quadraticTo(left + w * .5f, bottom - height * .18f, left + w * .1f, bottom)
                            quadraticTo(left, bottom, left, bottom - height * .35f)
                            close()
                        }
                    }
                }
                i++
            }
        }
        val shadowOffset = 1.dp.toPx()
        onDrawWithContent {
            drawContent()
            withTransform({ translate(0f, shadowOffset) }) {
                paths.forEach { drawPath(it, Color(0xFF85A8C9).copy(alpha = .8f)) }
            }
            paths.forEach { drawPath(it, Color(0xFFE9F5FF)) }
        }
    }
    Text(text, decorated, style = style, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        onTextLayout = { layout = it })
}
