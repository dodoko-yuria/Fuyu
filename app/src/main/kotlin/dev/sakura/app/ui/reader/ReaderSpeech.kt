package dev.sakura.app.ui.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sakura.app.R
import dev.sakura.app.uiText
import java.util.Locale
import dev.sakura.app.ui.SakuraAlertDialog

internal class ReaderSpeech(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    private var generation = 0
    private var chunks = emptyList<String>()
    private var index = 0
    private var localeTag = ""
    private var rate = 1f
    var status by mutableStateOf(0)
        private set // 0 idle, 1 preparing, 2 speaking, 3 paused, 4 unavailable

    fun start(texts: List<String>, language: String, speed: Float) {
        stop()
        val limit = TextToSpeech.getMaxSpeechInputLength().coerceAtMost(3000).coerceAtLeast(2)
        chunks = texts.flatMap { text ->
            val parts = mutableListOf<String>()
            var offset = 0
            while (offset < text.length) {
                var end = (offset + limit).coerceAtMost(text.length)
                if (end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end--
                if (end < text.length) {
                    val space = text.lastIndexOf(' ', end - 1)
                    if (space > offset + limit / 2) end = space + 1
                }
                text.substring(offset, end).trim().takeIf { it.isNotEmpty() }?.let(parts::add)
                offset = end
            }
            parts
        }
        if (chunks.isEmpty()) return
        localeTag = language.trim()
        rate = speed.coerceIn(0.5f, 2f)
        index = 0
        status = 1
        if (ready) speakCurrent() else {
            val token = generation
            engine = TextToSpeech(context.applicationContext) { result ->
                handler.post {
                    if (token != generation) return@post
                    ready = result == TextToSpeech.SUCCESS
                    if (!ready) fail() else {
                        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(utteranceId: String?) {
                                handler.post {
                                    if (utteranceId == "${generation}:${index}" && status == 2) {
                                        index++
                                        if (index < chunks.size) speakCurrent() else stop()
                                    }
                                }
                            }
                            @Deprecated("Deprecated in Android")
                            override fun onError(utteranceId: String?) {
                                handler.post { if (utteranceId == "${generation}:${index}" && status == 2) fail() }
                            }
                        })
                        speakCurrent()
                    }
                }
            }
        }
    }

    private fun speakCurrent() {
        val tts = engine ?: run { fail(); return }
        val locale = if (localeTag.isBlank()) Locale.getDefault() else Locale.forLanguageTag(localeTag)
        if (locale.language.isBlank() || tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) { fail(); return }
        tts.setSpeechRate(rate)
        status = 2
        val result = tts.speak(chunks.getOrNull(index).orEmpty(), TextToSpeech.QUEUE_FLUSH, null, "${generation}:${index}")
        if (result == TextToSpeech.ERROR) fail()
    }

    fun pause() {
        if (status != 2) return
        generation++
        status = 3
        engine?.stop()
    }
    fun resume() { if (status == 3) speakCurrent() }
    fun stop() {
        generation++
        status = 0
        chunks = emptyList()
        index = 0
        engine?.stop()
        if (!ready) { engine?.shutdown(); engine = null }
    }
    private fun fail() { stop(); status = 4 }
    fun close() { stop(); engine?.shutdown(); engine = null; ready = false; handler.removeCallbacksAndMessages(null) }
}

@Composable
internal fun ReaderSpeechDialog(speech: ReaderSpeech, texts: List<String>, onDismiss: () -> Unit) {
    var language by remember { mutableStateOf("") }
    var speed by remember { mutableStateOf(1f) }
    SakuraAlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.reader_speech)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(uiText(R.string.reader_speech_desc), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(value = language, onValueChange = { language = it }, singleLine = true, label = { Text(uiText(R.string.reader_speech_language)) }, supportingText = { Text(uiText(R.string.reader_speech_default)) })
            Text(uiText(R.string.reader_speech_speed) + ": " + "%.1f".format(speed))
            Slider(speed, { speed = it }, valueRange = 0.5f..2f)
            when (speech.status) {
                1 -> Text(uiText(R.string.reader_speech_wait))
                4 -> Text(uiText(R.string.reader_speech_error), color = MaterialTheme.colorScheme.error)
            }
        }
    }, confirmButton = {
        TextButton(enabled = texts.isNotEmpty(), onClick = { speech.start(texts, language, speed); onDismiss() }) { Text(uiText(R.string.reader_speech_start)) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } })
}
