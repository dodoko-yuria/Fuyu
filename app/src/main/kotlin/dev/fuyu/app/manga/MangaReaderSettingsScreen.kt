// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import dev.fuyu.app.R
import dev.fuyu.app.ui.ReaderOptionsSection
import dev.fuyu.app.ui.ReaderSwitch
import dev.fuyu.app.ui.SectionTitle
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.uiText
import kotlin.math.roundToInt

/** Full-screen reader settings use the same controls as the reader menu and defaults page. */
@Composable
internal fun MangaReaderSettingsScreen(
    state: MangaState,
    vm: MangaViewModel,
    onBack: () -> Unit,
) {
    val preferences by vm.readerPreferences.collectAsStateWithLifecycle()
    var hidden by rememberSaveable { mutableStateOf(false) }
    BackHandler { if (hidden) hidden = false else onBack() }
    if (hidden) {
        HiddenImagesScreen { hidden = false }
        return
    }
    SettingsScaffold(uiText(R.string.manga_reader_appearance), onBack) {
        SectionTitle(uiText(R.string.fuyu_reader_mode))
        ReaderModeSelector(state.mode, vm::setMode)
        TextButton(onClick = vm::setReaderAutoMode, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(uiText(R.string.kt_auto_mode))
        }

        ReaderSwitch(R.string.reader_manual_webtoon, preferences.manualWebtoon) {
            vm.setReaderPreferences(preferences.copy(manualWebtoon = it))
        }
        ReaderSwitch(R.string.reader_eink, preferences.eink) {
            vm.setReaderPreferences(preferences.copy(eink = it))
        }
        if (preferences.eink) {
            ReaderSwitch(R.string.reader_eink_white, preferences.einkWhite) {
                vm.setReaderPreferences(preferences.copy(einkWhite = it))
            }
            ReaderSlider(R.string.reader_eink_duration, preferences.einkDuration.toFloat(), 50f..500f) {
                vm.setReaderPreferences(preferences.copy(einkDuration = it.roundToInt()))
            }
            ReaderSlider(R.string.reader_eink_interval, preferences.einkInterval.toFloat(), 1f..10f) {
                vm.setReaderPreferences(preferences.copy(einkInterval = it.roundToInt()))
            }
        }
        ReaderSwitch(R.string.reader_economy, state.display.economy) {
            vm.setReaderDisplay(state.display.copy(economy = it))
        }
        ReaderSwitch(R.string.manga_trim, state.crop) { vm.toggleCrop() }
        SectionTitle(uiText(R.string.kt_fit))
        SettingsRadioRow(uiText(R.string.kt_fit), state.display.fit == ReaderFit.FIT) {
            vm.setReaderDisplay(state.display.copy(fit = ReaderFit.FIT))
        }
        SettingsRadioRow(uiText(R.string.kt_fit_width), state.display.fit == ReaderFit.WIDTH) {
            vm.setReaderDisplay(state.display.copy(fit = ReaderFit.WIDTH))
        }
        ReaderSlider(R.string.kt_page_gap, state.display.gap.toFloat(), 0f..48f) {
            vm.setReaderDisplay(state.display.copy(gap = it.roundToInt()))
        }
        ReaderSlider(R.string.kt_max_zoom, state.display.maxZoom, 1f..6f) {
            vm.setReaderDisplay(state.display.copy(maxZoom = it))
        }

        SectionTitle(uiText(R.string.kt_color))
        ReaderSwitch(R.string.fuyu_invert_colors, state.display.inverted) {
            vm.setReaderDisplay(state.display.copy(inverted = it))
        }
        ReaderSlider(R.string.kt_image_brightness, state.display.brightness, -1f..1f) {
            vm.setReaderDisplay(state.display.copy(brightness = it))
        }
        ReaderSlider(R.string.kt_contrast, state.display.contrast, .5f..2f) {
            vm.setReaderDisplay(state.display.copy(contrast = it))
        }
        ReaderSlider(R.string.kt_saturation, state.display.saturation, 0f..2f) {
            vm.setReaderDisplay(state.display.copy(saturation = it))
        }
        ReaderSlider(R.string.reader_auto_speed, preferences.autoSpeed, 10f..300f) {
            vm.setReaderPreferences(preferences.copy(autoSpeed = it))
        }

        SectionTitle(uiText(R.string.reader_defaults))
        ReaderOptionsSection(vm) { hidden = true }
        TextButton(onClick = vm::resetTitleReader, modifier = Modifier.padding(16.dp)) {
            Text(uiText(R.string.settings_reset))
        }
    }
}
