package dev.sakura.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Download
import androidx.compose.runtime.rememberCoroutineScope
import coil3.Image
import coil3.toBitmap
import coil3.request.allowHardware
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size

/** Картинка на весь экран: щипок — масштаб, перетаскивание, двойное нажатие — приблизить/сбросить, нажатие — закрыть. */
@Composable
fun ImageViewer(model: Any?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    // Полноэкранный просмотр грузит оригинал, а не уменьшенную копию: иначе при увеличении картинка расплывается.
    val request = remember(model) {
        if (model is ImageRequest) model.newBuilder().size(Size.ORIGINAL).allowHardware(false).build()
        else ImageRequest.Builder(ctx).data(model).size(Size.ORIGINAL).allowHardware(false).build()
    }
    var loaded by remember(request) { mutableStateOf<Image?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val source = loaded
        if (uri != null && source != null) scope.launch {
            saving = true
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    val bitmap = source.toBitmap()
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    } == true
                }.getOrDefault(false)
            }
            saving = false
            android.widget.Toast.makeText(ctx, ctx.getString(if (success) R.string.image_saved else R.string.image_save_failed), android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    SakuraDialog(
        onDismissRequest = onClose,
        systemBarBackground = Color.Black,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                        },
                        onTap = { if (scale == 1f) onClose() },
                    )
                },
        ) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = it.result.image },
                onError = { loaded = null },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            IconButton(onClick = { save.launch("Sakura-" + System.currentTimeMillis() + ".png") }, enabled = loaded != null && !saving,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(4.dp)) {
                Icon(Icons.Default.Download, uiText(R.string.image_save), tint = Color.White)
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(4.dp),
            ) { Icon(Icons.Default.Close, uiText(R.string.ui_131), tint = Color.White) }
        }
    }
}
