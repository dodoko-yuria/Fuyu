package dev.sakura.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Шрифт, импортированный пользователем (копия лежит в filesDir/fonts). */
data class ImportedFont(val path: String, val name: String)

/** Оформление читалки: размер, цвета текста и фона, шрифт. Цвет null означает «по теме приложения». */
class ReaderPrefs(private val context: Context) {
    private val prefs = context.getSharedPreferences("sakura_reader", Context.MODE_PRIVATE)

    private val _fontSize = MutableStateFlow(prefs.getFloat("fontSize", 18f))
    val fontSize: StateFlow<Float> = _fontSize.asStateFlow()

    private val _textColor = MutableStateFlow(readColor("textColor"))
    val textColor: StateFlow<Int?> = _textColor.asStateFlow()

    private val _bgColor = MutableStateFlow(readColor("bgColor"))
    val bgColor: StateFlow<Int?> = _bgColor.asStateFlow()

    /** FONT_SANS, FONT_SERIF или абсолютный путь к импортированному файлу. Раньше хранился флаг serif — переносим. */
    private val _fontId = MutableStateFlow(
        prefs.getString("fontId", null)?.let { id ->
            id.takeIf { it == FONT_SERIF || it == FONT_SANS }
                ?: OwnedResources.file(context, "fonts", id)?.takeIf { it.isFile }?.absolutePath
        } ?: if (prefs.getBoolean("serif", true)) FONT_SERIF else FONT_SANS
    )
    val fontId: StateFlow<String> = _fontId.asStateFlow()

    private val _fonts = MutableStateFlow(loadFonts())
    val fonts: StateFlow<List<ImportedFont>> = _fonts.asStateFlow()

    private val _autoScrollSpeed = MutableStateFlow(prefs.getFloat("autoScrollSpeed", 60f))
    /** Скорость автолистания, dp в секунду. */
    val autoScrollSpeed: StateFlow<Float> = _autoScrollSpeed.asStateFlow()

    fun setAutoScrollSpeed(v: Float) { _autoScrollSpeed.value = v; prefs.edit().putFloat("autoScrollSpeed", v).apply() }

    fun setFontSize(v: Float) { _fontSize.value = v; prefs.edit().putFloat("fontSize", v).apply() }

    fun setTextColor(c: Int?) { _textColor.value = c; writeColor("textColor", c) }

    fun setBgColor(c: Int?) { _bgColor.value = c; writeColor("bgColor", c) }

    // ----- Типографика и стиль текста -----
    private val _lineSpacing = MutableStateFlow(prefs.getFloat("lineSpacing", 1.55f))
    /** Межстрочный интервал: во сколько раз строка выше размера шрифта. */
    val lineSpacing: StateFlow<Float> = _lineSpacing.asStateFlow()
    fun setLineSpacing(v: Float) { _lineSpacing.value = v; prefs.edit().putFloat("lineSpacing", v).apply() }

    private val _paragraphGap = MutableStateFlow(prefs.getFloat("paragraphGap", 12f))
    /** Расстояние между абзацами, dp. */
    val paragraphGap: StateFlow<Float> = _paragraphGap.asStateFlow()
    fun setParagraphGap(v: Float) { _paragraphGap.value = v; prefs.edit().putFloat("paragraphGap", v).apply() }

    private val _margin = MutableStateFlow(prefs.getFloat("margin", 16f))
    /** Поля слева и справа, dp. */
    val margin: StateFlow<Float> = _margin.asStateFlow()
    fun setMargin(v: Float) { _margin.value = v; prefs.edit().putFloat("margin", v).apply() }

    private val _align = MutableStateFlow(prefs.getString("align", ALIGN_SOURCE) ?: ALIGN_SOURCE)
    /** ALIGN_SOURCE, ALIGN_LEFT, ALIGN_CENTER, ALIGN_JUSTIFY или ALIGN_RIGHT. */
    val align: StateFlow<String> = _align.asStateFlow()
    fun setAlign(v: String) { _align.value = v; prefs.edit().putString("align", v).apply() }

    private val _indent = MutableStateFlow(prefs.getBoolean("indent", false))
    /** Красная строка: отступ в первой строке абзаца. */
    val indent: StateFlow<Boolean> = _indent.asStateFlow()
    fun setIndent(v: Boolean) { _indent.value = v; prefs.edit().putBoolean("indent", v).apply() }

    private val _bold = MutableStateFlow(prefs.getBoolean("bold", false))
    val bold: StateFlow<Boolean> = _bold.asStateFlow()
    fun setBold(v: Boolean) { _bold.value = v; prefs.edit().putBoolean("bold", v).apply() }

    private val _italic = MutableStateFlow(prefs.getBoolean("italic", false))
    val italic: StateFlow<Boolean> = _italic.asStateFlow()
    fun setItalic(v: Boolean) { _italic.value = v; prefs.edit().putBoolean("italic", v).apply() }

    private val _shadow = MutableStateFlow(prefs.getBoolean("shadow", false))
    val shadow: StateFlow<Boolean> = _shadow.asStateFlow()
    fun setShadow(v: Boolean) { _shadow.value = v; prefs.edit().putBoolean("shadow", v).apply() }

    private val _volumeScroll = MutableStateFlow(prefs.getBoolean("volumeScroll", false))
    val volumeScroll = _volumeScroll.asStateFlow()
    fun setVolumeScroll(v: Boolean) { _volumeScroll.value = v; prefs.edit().putBoolean("volumeScroll", v).apply() }

    private val _keepAwake = MutableStateFlow(prefs.getBoolean("keepAwake", false))
    val keepAwake = _keepAwake.asStateFlow()
    fun setKeepAwake(v: Boolean) { _keepAwake.value = v; prefs.edit().putBoolean("keepAwake", v).apply() }

    private val _lockOrientation = MutableStateFlow(prefs.getBoolean("lockOrientation", false))
    val lockOrientation = _lockOrientation.asStateFlow()
    fun setLockOrientation(v: Boolean) { _lockOrientation.value = v; prefs.edit().putBoolean("lockOrientation", v).apply() }

    private val _readerBrightness = MutableStateFlow(prefs.getFloat("readerBrightness", -1f))
    val readerBrightness = _readerBrightness.asStateFlow()
    fun setReaderBrightness(v: Float) { _readerBrightness.value = v; prefs.edit().putFloat("readerBrightness", v).apply() }

    private val _letterSpacing = MutableStateFlow(prefs.getFloat("letterSpacing", 0f))
    val letterSpacing = _letterSpacing.asStateFlow()
    fun setLetterSpacing(v: Float) { _letterSpacing.value = v; prefs.edit().putFloat("letterSpacing", v).apply() }

    private val _fontWeight = MutableStateFlow(prefs.getInt("fontWeight", 400))
    val fontWeight = _fontWeight.asStateFlow()
    fun setFontWeight(v: Int) { _fontWeight.value = v; prefs.edit().putInt("fontWeight", v).apply() }

    private val oldTapPreset = prefs.getInt("tapZones", 0)
    private val _customTapZones = MutableStateFlow(prefs.getBoolean("customTapZones", oldTapPreset != 0))
    val customTapZones = _customTapZones.asStateFlow()
    private val _tapLayout = MutableStateFlow(
        prefs.getString("tapLayout", null)?.split(',')?.mapNotNull { it.toIntOrNull() }
            ?.takeIf { it.size == 9 && it.all { action -> action in 0..5 } && 0 in it }
            ?: List(9) { i -> when (oldTapPreset) {
                1 -> listOf(1, 0, 2)[i % 3]
                2 -> listOf(2, 0, 1)[i % 3]
                else -> 0
            } }
    )
    val tapLayout = _tapLayout.asStateFlow()
    fun setCustomTapZones(value: Boolean) {
        _customTapZones.value = value
        prefs.edit().putBoolean("customTapZones", value).apply()
    }
    fun setTapAction(index: Int, action: Int) {
        if (index !in 0..8 || action !in 0..5) return
        val next = _tapLayout.value.toMutableList().apply { this[index] = action }.toList()
        if (0 !in next) return
        _tapLayout.value = next
        prefs.edit().putString("tapLayout", next.joinToString(",")).apply()
    }
    fun resetTapLayout() {
        _tapLayout.value = List(9) { 0 }
        prefs.edit().putString("tapLayout", _tapLayout.value.joinToString(",")).apply()
    }

    private val _pagedReader = MutableStateFlow(prefs.getBoolean("pagedReader", false))
    val pagedReader = _pagedReader.asStateFlow()
    fun setPagedReader(value: Boolean) { _pagedReader.value = value; prefs.edit().putBoolean("pagedReader", value).apply() }

    private val _preloadNext = MutableStateFlow(prefs.getBoolean("preloadNext", false))
    val preloadNext = _preloadNext.asStateFlow()
    fun setPreloadNext(value: Boolean) { _preloadNext.value = value; prefs.edit().putBoolean("preloadNext", value).apply() }

    // ----- Рендерер главы (отдельно от встроенного браузера) -----
    private val _webReader = MutableStateFlow(prefs.getBoolean("webReader", false))
    val webReader: StateFlow<Boolean> = _webReader.asStateFlow()
    fun setWebReader(v: Boolean) { _webReader.value = v; prefs.edit().putBoolean("webReader", v).apply() }

    private val _enhancedNative = MutableStateFlow(prefs.getBoolean("enhancedNative", true))
    val enhancedNative: StateFlow<Boolean> = _enhancedNative.asStateFlow()
    fun setEnhancedNative(v: Boolean) { _enhancedNative.value = v; prefs.edit().putBoolean("enhancedNative", v).apply() }

    private val _chapterCss = MutableStateFlow(prefs.getString("chapterCss", "").orEmpty())
    val chapterCss = _chapterCss.asStateFlow()
    fun setChapterCss(v: String) { _chapterCss.value = v; prefs.edit().putString("chapterCss", v).apply() }
    private val _chapterJs = MutableStateFlow(prefs.getString("chapterJs", "").orEmpty())
    val chapterJs = _chapterJs.asStateFlow()
    fun setChapterJs(v: String) { _chapterJs.value = v; prefs.edit().putString("chapterJs", v).apply() }

    /** Возвращает интервалы, поля, выравнивание и начертание к значениям по умолчанию. */
    fun resetTypography() {
        setLineSpacing(1.55f); setParagraphGap(12f); setMargin(16f); setAlign(ALIGN_SOURCE)
        setIndent(false); setBold(false); setItalic(false); setShadow(false)
        setLetterSpacing(0f); setFontWeight(400)
    }

    fun setFont(id: String) {
        require(id == FONT_SERIF || id == FONT_SANS || OwnedResources.file(context, "fonts", id)?.isFile == true) { "Invalid font file" }
        _fontId.value = if (id == FONT_SERIF || id == FONT_SANS) id else checkNotNull(OwnedResources.file(context, "fonts", id)).absolutePath
        prefs.edit().putString("fontId", if (id == FONT_SERIF || id == FONT_SANS) id else "fonts/" + File(id).name).apply()
    }

    /** Сброс цветов и шрифта (размер не трогаем). */
    fun resetAppearance() {
        setTextColor(null)
        setBgColor(null)
        setFont(FONT_SERIF)
        resetTypography()
    }

    /** Копирует выбранный файл шрифта в хранилище приложения. Возвращает false, если это не TTF/OTF. */
    suspend fun importFont(uri: Uri): Boolean = try {
        val display = withContext(Dispatchers.IO) {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }
        val name = (display ?: "font").substringBeforeLast('.').ifBlank { "font" }.take(160)
        val out = importResource(context, uri, "fonts", 16L * 1024 * 1024, ".ttf") { file ->
            val magic = file.inputStream().use { input -> ByteArray(4).also { input.read(it) } }
            val valid = magic.contentEquals(byteArrayOf(0, 1, 0, 0)) || String(magic) in setOf("OTTO", "true", "ttcf")
            valid && runCatching { android.graphics.Typeface.createFromFile(file) }.isSuccess
        }
        _fonts.update { it + ImportedFont(out.absolutePath, name) }
        saveFonts()
        setFont(out.absolutePath)
        true
    } catch (error: kotlinx.coroutines.CancellationException) { throw error }
    catch (error: Exception) {
        dev.sakura.plugin.AppLog.w("storage", "Cannot import font", error)
        false
    }

    fun removeFont(font: ImportedFont) {
        val file = OwnedResources.file(context, "fonts", font.path) ?: return
        if (file.exists() && !file.delete()) throw java.io.IOException("Cannot remove imported font")
        _fonts.update { list -> list.filterNot { it.path == font.path } }
        saveFonts()
        if (_fontId.value == font.path) setFont(FONT_SERIF)
    }

    private fun readColor(key: String): Int? = if (prefs.contains(key)) prefs.getInt(key, 0) else null

    private fun writeColor(key: String, c: Int?) {
        prefs.edit().apply { if (c == null) remove(key) else putInt(key, c) }.apply()
    }

    private fun loadFonts(): List<ImportedFont> = runCatching {
        val a = JSONArray(prefs.getString("fonts", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i) }
            .mapNotNull { item -> OwnedResources.file(context, "fonts", item.getString("p"))?.takeIf { it.isFile }?.let { ImportedFont(it.absolutePath, item.getString("n")) } }
    }.getOrDefault(emptyList())

    private fun saveFonts() {
        val a = JSONArray()
        _fonts.value.forEach { a.put(JSONObject().put("p", "fonts/" + File(it.path).name).put("n", it.name)) }
        prefs.edit().putString("fonts", a.toString()).apply()
    }

    companion object {
        const val ALIGN_SOURCE = "source"
        const val ALIGN_LEFT = "left"
        const val ALIGN_CENTER = "center"
        const val ALIGN_JUSTIFY = "justify"
        const val ALIGN_RIGHT = "right"
        const val FONT_SANS = "sans"
        const val FONT_SERIF = "serif"
    }
}
