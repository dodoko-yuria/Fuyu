package dev.fuyu.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.fuyu.app.source.SourceBrowserActivity
import dev.fuyu.app.source.SourceBrowserRequired
import dev.sakura.app.R
import dev.sakura.app.uiText

@Composable
fun SourceBrowserButton(action: SourceBrowserRequired, onReturn: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { onReturn() }
    Button(onClick = { launcher.launch(SourceBrowserActivity.intent(context, action)) }) {
        Text(uiText(R.string.manga_open_site))
    }
}
