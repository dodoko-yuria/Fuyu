package dev.fuyu.app.ui.settings

import android.content.Context
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Reorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.domain.theme.AccentColorRules
import dev.fuyu.app.domain.navigation.MainTabIds
import dev.fuyu.app.domain.theme.ThemeMode
import dev.fuyu.app.ui.FuyuSettingsPageIds
import dev.fuyu.app.ui.model.SettingsViewModel
import dev.fuyu.app.ui.theme.ApplyFuyuDialogSystemBars

private data class Choice(val id: String, val labelRes: Int)

private data class AccentPreset(val name: Int, val color: Int)

private val accentPresets = listOf(
    AccentPreset(R.string.accent_blue, 0xFF2196F3.toInt()),
    AccentPreset(R.string.accent_red, 0xFFE53935.toInt()),
    AccentPreset(R.string.accent_orange, 0xFFFB8C00.toInt()),
    AccentPreset(R.string.accent_yellow, 0xFFFDD835.toInt()),
    AccentPreset(R.string.accent_green, 0xFF43A047.toInt()),
    AccentPreset(R.string.accent_cyan, 0xFF00ACC1.toInt()),
    AccentPreset(R.string.accent_purple, 0xFF8E24AA.toInt()),
    AccentPreset(R.string.accent_pink, 0xFFEC407A.toInt()),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    pageId: String,
    settingsViewModel: SettingsViewModel,
    onOpenPage: (String) -> Unit,
    onBack: () -> Unit,
) {
    val title = when (pageId) {
        FuyuSettingsPageIds.APPEARANCE -> R.string.appearance_title
        FuyuSettingsPageIds.NAVIGATION -> R.string.navigation_title
        FuyuSettingsPageIds.ABOUT -> R.string.about_title
        else -> R.string.settings_title
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(title)) },
                navigationIcon = {
                    if (pageId != FuyuSettingsPageIds.HOME) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.navigate_back),
                            )
                        }
                    }
                },
            )
        },
    ) { insets ->
        when (pageId) {
            FuyuSettingsPageIds.APPEARANCE -> AppearancePage(
                viewModel = settingsViewModel,
                modifier = Modifier.padding(insets),
            )
            FuyuSettingsPageIds.NAVIGATION -> NavigationPage(
                settingsViewModel = settingsViewModel,
                modifier = Modifier.padding(insets),
            )
            FuyuSettingsPageIds.ABOUT -> AboutPage(
                modifier = Modifier.padding(insets),
            )
            else -> SettingsHomePage(
                modifier = Modifier.padding(insets),
                onOpenPage = onOpenPage,
            )
        }
    }
}

@Composable
private fun SettingsHomePage(
    modifier: Modifier = Modifier,
    onOpenPage: (String) -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = stringResource(R.string.settings_group_general),
            modifier = Modifier.padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        SettingsDestination(
            icon = Icons.Default.Palette,
            title = stringResource(R.string.appearance_title),
            supporting = stringResource(R.string.appearance_summary),
            onClick = { onOpenPage(FuyuSettingsPageIds.APPEARANCE) },
        )
        SettingsDestination(
            icon = Icons.Default.Reorder,
            title = stringResource(R.string.navigation_title),
            supporting = stringResource(R.string.navigation_summary),
            onClick = { onOpenPage(FuyuSettingsPageIds.NAVIGATION) },
        )
        SettingsDestination(
            icon = Icons.Default.Info,
            title = stringResource(R.string.about_title),
            supporting = stringResource(R.string.about_summary),
            onClick = { onOpenPage(FuyuSettingsPageIds.ABOUT) },
        )
    }
}

@Composable
private fun SettingsDestination(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    supporting: String,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(supporting) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun AppearancePage(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
) {
    val mode by viewModel.themeMode.collectAsStateWithLifecycle()
    val accent by viewModel.accent.collectAsStateWithLifecycle()
    val materialYou by viewModel.materialYou.collectAsStateWithLifecycle()
    val canUseMaterialYou = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    var modeDialogOpen by rememberSaveable { mutableStateOf(false) }
    var customAccentDialogOpen by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
    ) {
        Text(
            text = stringResource(R.string.appearance_theme_group),
            modifier = Modifier.padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.theme_mode_title)) },
            supportingContent = { Text(stringResource(modeTitle(mode))) },
            leadingContent = { Icon(Icons.Default.Palette, contentDescription = null) },
            modifier = Modifier.clickable { modeDialogOpen = true },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.material_you_title)) },
            supportingContent = {
                Text(
                    stringResource(
                        if (!canUseMaterialYou) R.string.material_you_unavailable
                        else if (materialYou) R.string.material_you_enabled_summary
                        else R.string.material_you_disabled_summary,
                    ),
                )
            },
            leadingContent = { Icon(Icons.Default.ColorLens, contentDescription = null) },
            trailingContent = {
                Switch(
                    checked = materialYou && canUseMaterialYou,
                    onCheckedChange = null,
                    enabled = canUseMaterialYou,
                )
            },
            modifier = Modifier.clickable(enabled = canUseMaterialYou) {
                viewModel.setMaterialYou(!materialYou)
            },
        )
        if (!materialYou || !canUseMaterialYou) {
            Text(
                text = stringResource(R.string.accent_group),
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            accentPresets.chunked(4).forEach { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    row.forEach { preset ->
                        AccentButton(
                            modifier = Modifier.weight(1f),
                            color = Color(preset.color),
                            label = stringResource(preset.name),
                            selected = accent == preset.color,
                            onClick = { viewModel.setAccent(preset.color) },
                        )
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            FilterChip(
                selected = accentPresets.none { it.color == accent },
                onClick = { customAccentDialogOpen = true },
                label = { Text(stringResource(R.string.accent_custom)) },
                leadingIcon = {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(Color(accent)),
                    )
                },
                modifier = Modifier.padding(start = 12.dp, top = 8.dp),
            )
        } else {
            Text(
                text = stringResource(R.string.dynamic_colors_override_accent),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (modeDialogOpen) {
        val choices = ThemeMode.entries.map { modeChoice ->
            Choice(modeChoice.id, modeTitle(modeChoice))
        }
        ChoiceDialog(
            title = stringResource(R.string.theme_mode_title),
            choices = choices,
            selectedId = mode.id,
            onDismiss = { modeDialogOpen = false },
            onSelect = { viewModel.setThemeMode(ThemeMode.fromId(it)) },
        )
    }

    if (customAccentDialogOpen) {
        CustomAccentDialog(
            initialAccent = accent,
            onDismiss = { customAccentDialogOpen = false },
            onSave = {
                viewModel.setAccent(it)
                customAccentDialogOpen = false
            },
        )
    }
}

@Composable
private fun AccentButton(
    modifier: Modifier,
    color: Color,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = label },
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                    shape = CircleShape,
                )
                .padding(3.dp)
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = if (color.luminance() < 0.45f) Color.White else Color.Black,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun NavigationPage(
    settingsViewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
) {
    val startup by settingsViewModel.startupTab.collectAsStateWithLifecycle()
    val order by settingsViewModel.tabOrder.collectAsStateWithLifecycle()
    var startupDialogOpen by rememberSaveable { mutableStateOf(false) }
    val availableChoices = MainTabIds.stableOrder
        .filter { it in MainTabIds.availableNow }
        .map { Choice(it, tabTitle(it)) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
    ) {
        Text(
            text = stringResource(R.string.navigation_start_group),
            modifier = Modifier.padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.startup_tab_title)) },
            supportingContent = { Text(stringResource(tabTitle(startup))) },
            leadingContent = { Icon(Icons.Default.Home, contentDescription = null) },
            modifier = Modifier.clickable { startupDialogOpen = true },
        )
        Text(
            text = stringResource(R.string.navigation_order_group),
            modifier = Modifier.padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        order.forEachIndexed { index, id ->
            val available = id in MainTabIds.availableNow
            val title = stringResource(tabTitle(id))
            ListItem(
                headlineContent = { Text(title) },
                supportingContent = {
                    Text(
                        stringResource(
                            if (available) R.string.navigation_tab_available
                            else R.string.navigation_tab_later,
                        ),
                    )
                },
                leadingContent = { Icon(Icons.Default.Reorder, contentDescription = null) },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            enabled = index > 0,
                            onClick = { settingsViewModel.moveTab(id, -1) },
                        ) {
                            Icon(
                                Icons.Default.ArrowUpward,
                                contentDescription = stringResource(R.string.move_up_named, title),
                            )
                        }
                        IconButton(
                            enabled = index < order.lastIndex,
                            onClick = { settingsViewModel.moveTab(id, 1) },
                        ) {
                            Icon(
                                Icons.Default.ArrowDownward,
                                contentDescription = stringResource(R.string.move_down_named, title),
                            )
                        }
                    }
                },
            )
        }
    }

    if (startupDialogOpen) {
        ChoiceDialog(
            title = stringResource(R.string.startup_tab_title),
            choices = availableChoices,
            selectedId = startup,
            onDismiss = { startupDialogOpen = false },
            onSelect = { settingsViewModel.setStartupTab(it) },
        )
    }
}

@Composable
private fun AboutPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val versionName = rememberVersionName(context)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
    ) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.about_app_name)) },
            supportingContent = { Text(stringResource(R.string.app_name)) },
            leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.about_version_title)) },
            supportingContent = { Text(versionName) },
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun rememberVersionName(context: Context): String =
    androidx.compose.runtime.remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
            ?: context.getString(R.string.version_unknown)
    }

@Composable
private fun ChoiceDialog(
    title: String,
    choices: List<Choice>,
    selectedId: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .selectableGroup(),
            ) {
                ApplyFuyuDialogSystemBars()
                choices.forEach { choice ->
                    val selected = choice.id == selectedId
                    ListItem(
                        headlineContent = { Text(stringResource(choice.labelRes)) },
                        leadingContent = {
                            RadioButton(selected = selected, onClick = null)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onSelect(choice.id); onDismiss() },
                            ),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
private fun CustomAccentDialog(
    initialAccent: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    var value by rememberSaveable(initialAccent) {
        mutableStateOf("#${(initialAccent and 0x00FFFFFF).toString(16).padStart(6, '0').uppercase()}")
    }
    val parsed = AccentColorRules.parseHex(value)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.accent_custom)) },
        text = {
            Column {
                ApplyFuyuDialogSystemBars()
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(stringResource(R.string.accent_hex_label)) },
                    supportingText = {
                        Text(
                            stringResource(
                                if (parsed == null) R.string.accent_hex_error
                                else R.string.accent_hex_hint,
                            ),
                        )
                    },
                    isError = parsed == null,
                    singleLine = true,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null,
                onClick = { parsed?.let(onSave) },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
    )
}

private fun tabTitle(tabId: String): Int = when (tabId) {
    MainTabIds.HISTORY -> R.string.tab_history
    MainTabIds.LIBRARY -> R.string.library_title
    MainTabIds.FEED -> R.string.tab_feed
    MainTabIds.SOURCES -> R.string.tab_sources
    else -> R.string.settings_title
}

private fun modeTitle(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
    ThemeMode.AMOLED -> R.string.theme_amoled
}
