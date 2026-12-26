package dev.sakura.app.ui

import dev.sakura.app.uiText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.size.Size
import dev.sakura.app.R
import dev.sakura.plugin.NetworkLog
import java.io.File

/** Ошибка + «Повторить». Если сайт отдал страницу защиты, добавляется кнопка прохождения проверки. */
@Composable
fun ErrorBox(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onChallenge: (() -> Unit)? = null,
) {
    val challenge by NetworkLog.challenge.collectAsStateWithLifecycle()
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(message, color = MaterialTheme.colorScheme.error, maxLines = 8)
        val ch = challenge
        if (ch != null && onChallenge != null) {
            Text(uiText(R.string.ui_167, ch.host))
            Button(onClick = onChallenge) { Text(uiText(R.string.ui_168)) }
            SakuraTonalButton(onClick = onRetry) { Text(uiText(R.string.ui_169)) }
        } else {
            Button(onClick = onRetry) { Text(uiText(R.string.ui_169)) }
        }
    }
}

/** Модель для Coil: обычный URL или запрос с заголовками плагина (imageRequestInit). */
@Composable
fun imageModel(url: String?, headers: Map<String, String>): Any? {
    if (url == null) return null
    if (url.startsWith("file:")) return remember(url) { runCatching { File(java.net.URI(url)) }.getOrNull() }
    // Плагин мог отдать обложку готовыми данными (data:image/...;base64,...), например через blob().
    if (url.startsWith("data:")) return remember(url) { decodeDataUri(url) ?: url }
    val ctx = LocalContext.current
    if (headers.isEmpty()) {
        val proxy = ctx.getSharedPreferences("sakura_network", android.content.Context.MODE_PRIVATE).getBoolean("imageProxy", false)
        val uri = android.net.Uri.parse(url)
        if (proxy && uri.scheme == "https" && uri.host?.contains('.') == true &&
            uri.userInfo == null && uri.query == null && uri.fragment == null &&
            !uri.host.orEmpty().endsWith(".invalid") && uri.host != "wsrv.nl" && !uri.host.orEmpty().endsWith(".local") &&
            !uri.host.orEmpty().all { it.isDigit() || it == '.' }) {
            return android.net.Uri.parse("https://wsrv.nl/").buildUpon().appendQueryParameter("url", url)
                .appendQueryParameter("output", "webp").build().toString()
        }
        return url
    }
    return remember(url, headers) {
        val h = NetworkHeaders.Builder().apply {
            dev.sakura.app.data.SourceImages.unscoped(headers).forEach { (key, value) -> set(key, value) }
        }.build()
        ImageRequest.Builder(ctx).data(url).httpHeaders(h).build()
    }
}

private fun decodeDataUri(uri: String): ByteArray? = runCatching {
    android.util.Base64.decode(uri.substringAfter("base64,"), android.util.Base64.DEFAULT)
}.getOrNull()

/** Значок «в библиотеке» на карточке: сердечко в круге. */
@Composable
fun HeartBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(24.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Favorite, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

/** Значок «книга завершена» (прочитаны все главы): двойная галочка в скруглённом квадрате. */
@Composable
fun FinishedBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(24.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.DoneAll, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

/** Обложка: выбранный пользователем файл важнее обложки с сайта. */
@Composable
fun coverModel(customFile: String?, url: String?, headers: Map<String, String>): Any? =
    if (customFile != null) File(customFile) else imageModel(url, headers)

/** Обложка: индикатор только во время загрузки, нейтральный фон при отсутствии или ошибке. */
@Composable
fun CoverImage(model: Any?, modifier: Modifier = Modifier) {
    var loading by remember(model) { mutableStateOf(model != null) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
            onLoading = { loading = true },
            onSuccess = { loading = false },
            onError = { loading = false },
        )
        if (loading && model != null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

/** Иллюстрации глав грузятся в исходном размере, без уменьшения. Заголовки плагина (imageRequestInit) добавляются как раньше. */
@Composable
fun originalImageModel(url: String, site: String, headers: Map<String, String>): Any {
    val ctx = LocalContext.current
    return remember(ctx, url, site, headers) { originalImageRequest(ctx, url, site, headers) }
}

internal fun originalImageRequest(ctx: android.content.Context, url: String, site: String, headers: Map<String, String>): ImageRequest =
    ImageRequest.Builder(ctx).data(url).size(Size.ORIGINAL).httpHeaders(NetworkHeaders.Builder().apply {
        dev.sakura.app.data.SourceImages.headers(site, headers).forEach { (key, value) -> set(key, value) }
    }.build()).build()
