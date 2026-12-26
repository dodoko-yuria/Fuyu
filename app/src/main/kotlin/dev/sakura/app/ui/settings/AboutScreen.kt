package dev.sakura.app.ui.settings

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.koinInject
import dev.sakura.app.data.AppThemePrefs
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp

private data class Credit(val name: String, val what: String, val url: String? = null)

private val credits get() = listOf(
    Credit(
        uiText(R.string.ui_441),
        uiText(R.string.ui_442),
        "https://github.com/LNReader/lnreader-plugins",
    ),
    Credit(
        uiText(R.string.ui_443),
        uiText(R.string.ui_444),
        "https://github.com/andarcanum/Tadami-Aniyomi-fork",
    ),
    Credit(
        uiText(R.string.ui_445),
        uiText(R.string.ui_446),
        "https://github.com/aniyomiorg/aniyomi",
    ),
    Credit(uiText(R.string.ui_447), uiText(R.string.ui_448)),
    Credit("QuickJS (quickjs-kt)", uiText(R.string.ui_449)),
    Credit("Cheerio, htmlparser2, dayjs", uiText(R.string.ui_450)),
    Credit("Jetpack Compose, Material 3, Koin, Coil, OkHttp, Jsoup", uiText(R.string.ui_451)),
)

@Composable
fun AboutPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val version = remember(ctx) {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    val theme: AppThemePrefs = koinInject()
    val materialYou by theme.materialYou.collectAsStateWithLifecycle()
    val icon = remember(ctx) {
        runCatching { ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(192, 192).asImageBitmap() }.getOrNull()
    }
    SettingsScaffold(uiText(R.string.ui_403), onBack) {
        Column(Modifier.padding(16.dp)) {
            if (materialYou && android.os.Build.VERSION.SDK_INT >= 31) {
                Box(Modifier.padding(bottom = 8.dp).size(72.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.mipmap.ic_launcher_monochrome), contentDescription = "Sakura",
                        modifier = Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            } else if (icon != null) Image(icon, contentDescription = "Sakura", modifier = Modifier.padding(bottom = 8.dp).size(72.dp))
            Text("Sakura", style = MaterialTheme.typography.headlineMedium)
            Text(uiText(R.string.ui_452, version), style = MaterialTheme.typography.bodyMedium)
            Text(
                uiText(R.string.ui_453),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        SectionTitle(uiText(R.string.ui_454))
        credits.forEach { c ->
            Column(
                Modifier
                    .then(if (c.url != null) Modifier.clickable { uri.openUri(c.url) } else Modifier)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(c.name, style = MaterialTheme.typography.titleSmall)
                Text(c.what, style = MaterialTheme.typography.bodySmall)
                if (c.url != null) Text(c.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        SectionTitle(uiText(R.string.ui_455))
        Text(
            uiText(R.string.ui_456) +
                uiText(R.string.ui_457),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
