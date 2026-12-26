package dev.sakura.plugin

import android.content.Context
import android.util.AtomicFile
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Нативное хранилище для `@libs/storage`. Ключи изолированы по id плагина. */
/** A browser storage snapshot belongs to one installed source and its exact HTTPS origin. */
internal data class WebSession(val origin: String, val local: String, val session: String)

fun sourceOrigin(url: String): String? {
    val parsed = url.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() } ?: return null
    return parsed.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().removeSuffix("/")
}

class PluginStorage(context: Context) {
    // Neither Sakura ZIP backup nor Android Auto Backup includes noBackupFilesDir.
    private val webDir = File(context.noBackupFilesDir, "source_web_sessions")
    private val webSessions = HashMap<String, WebSession?>()

    private fun webFile(id: String): AtomicFile {
        val hash = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return AtomicFile(File(webDir, "$hash.json"))
    }

    @Synchronized
    internal fun webSession(id: String, site: String?): WebSession? {
        val origin = site?.let(::sourceOrigin) ?: return null
        if (!webSessions.containsKey(id)) {
            webSessions[id] = runCatching {
                val o = JSONObject(webFile(id).readFully().toString(Charsets.UTF_8))
                WebSession(o.getString("origin"), o.getJSONObject("local").toString(), "{}")
            }.getOrNull()
        }
        return webSessions[id]?.takeIf { it.origin == origin }
    }

    @Synchronized
    internal fun saveWebSession(id: String, site: String, raw: String) {
        val origin = requireNotNull(sourceOrigin(site))
        require(raw.length <= 1_048_576) { "Source storage too large" }
        val data = JSONObject(raw)
        require(data.getString("origin") == origin) { "Source origin mismatch" }
        fun checked(name: String): JSONObject {
            val o = data.getJSONObject(name)
            require(o.length() <= 2048 && o.keys().asSequence().all { o.opt(it) is String })
            return o
        }
        val local = checked("local")
        val session = checked("session")
        if (!webDir.isDirectory && !webDir.mkdirs()) throw java.io.IOException("Cannot create source storage")
        val file = webFile(id)
        val out = file.startWrite()
        try {
            // sessionStorage survives only within the current app process.
            out.write(JSONObject().put("origin", origin).put("local", local).toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (t: Throwable) {
            file.failWrite(out)
            throw t
        }
        webSessions[id] = WebSession(origin, local.toString(), session.toString())
        // RLIB caches its Bearer credential under this key. Never restore an old copy from settings.
        if (id == "RLIB") set(id, "user", null)
    }

    @Synchronized
    internal fun clearWebSession(id: String) {
        webFile(id).delete()
        webSessions.remove(id)
        if (id == "RLIB") set(id, "user", null)
    }

    @Synchronized
    internal fun clearWebSessions() {
        if (webDir.exists() && !webDir.deleteRecursively()) throw java.io.IOException("Cannot clear source storage")
        webSessions.clear()
        set("RLIB", "user", null)
    }

    private val prefs = context.getSharedPreferences("sakura_plugin_storage", Context.MODE_PRIVATE)
    fun get(pluginId: String, key: String): String? = prefs.getString("$pluginId:$key", null)
    fun set(pluginId: String, key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove("$pluginId:$key") else putString("$pluginId:$key", value) }.apply()
    }
}

/** libs.js + bootstrap.js из assets/js (читаются один раз). */
class JsAssets(private val context: Context) {
    val libs: String by lazy { read("js/libs.js") }
    val bootstrap: String by lazy { read("js/bootstrap.js") }
    private fun read(path: String) = context.assets.open(path).bufferedReader().use { it.readText() }
}
