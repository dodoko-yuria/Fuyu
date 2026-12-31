// SPDX-License-Identifier: GPL-3.0-only
// Adapted from Kotatsu-Redo AnimatedPages memory limits and content detection (7f8b37758c2c).
package dev.fuyu.app.manga

import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal fun possibleAnimatedImage(header: ByteArray): Boolean {
    fun matches(at: Int, s: String) = at + s.length <= header.size && s.indices.all { header[at + it] == s[it].code.toByte() }
    return matches(0, "GIF87a") || matches(0, "GIF89a") ||
        (matches(0, "RIFF") && matches(8, "WEBP") && matches(12, "VP8X") && header.size > 20 && header[20].toInt() and 2 != 0)
}
internal fun animationSample(width: Int, height: Int, maxPixels: Long): Int {
    if (width <= 0 || height <= 0 || maxPixels <= 0) return 1
    var sample = 1
    while (width.toLong() * height / sample / sample > maxPixels && sample < 16) sample *= 2
    return sample
}

@RequiresApi(28)
private fun decodeAnimation(file: File): AnimatedImageDrawable? {
    val header = file.inputStream().use { input -> val b = ByteArray(32); val n = input.read(b); b.copyOf(n.coerceAtLeast(0)) }
    if (!possibleAnimatedImage(header)) return null
    val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
        if (!info.isAnimated) throw IllegalArgumentException("Still image")
        val size = info.size
        val sample = animationSample(size.width, size.height, 4_000_000L)
        if (sample > 1) decoder.setTargetSampleSize(sample)
    }
    return drawable as? AnimatedImageDrawable
}

@Composable
internal fun ReaderAnimatedImage(file: File, modifier: Modifier, display: ReaderDisplay, onAvailable: (Boolean) -> Unit) {
    if (Build.VERSION.SDK_INT < 28) { LaunchedEffect(file) { onAvailable(false) }; return }
    val animation by produceState<AnimatedImageDrawable?>(null, file) {
        value = try { withContext(Dispatchers.IO) { runCatching { decodeAnimation(file) }.getOrNull() } }
        catch (e: CancellationException) { throw e }
        onAvailable(value != null)
    }
    val drawable = animation ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(drawable, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> drawable.start()
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> drawable.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) drawable.start()
        onDispose { lifecycle.removeObserver(observer); drawable.stop() }
    }
    AndroidView(factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } }, modifier = modifier,
        update = { it.setImageDrawable(drawable); it.colorFilter = ColorMatrixColorFilter(readerColorMatrix(display)) })
}
