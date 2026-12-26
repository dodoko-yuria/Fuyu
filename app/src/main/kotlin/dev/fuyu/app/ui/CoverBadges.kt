package dev.fuyu.app.ui
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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

