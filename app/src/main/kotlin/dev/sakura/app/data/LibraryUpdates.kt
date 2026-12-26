package dev.sakura.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.BatteryManager
import android.util.AtomicFile
import androidx.work.*
import dev.sakura.plugin.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.concurrent.TimeUnit

/** 0 = disabled; -1 = application startup; otherwise hours. */
data class UpdateOptions(val hours: Int = 0, val wifi: Boolean = true,
    val unmetered: Boolean = false, val charging: Boolean = false,
    val metadata: Boolean = true, val notifications: Boolean = true,
    val skipCompleted: Boolean = true, val excludedCategories: Set<String> = emptySet(), val excludedSources: Set<String> = emptySet())

class UpdatePrefs(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("sakura_library_updates", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(UpdateOptions(
        prefs.getInt("hours", 0).coerceIn(-1, 720), prefs.getBoolean("wifi", true),
        prefs.getBoolean("unmetered", app.getSharedPreferences("sakura_network", Context.MODE_PRIVATE).getBoolean("updateUnmetered", false)), prefs.getBoolean("charging", false),
        prefs.getBoolean("metadata", true), prefs.getBoolean("notifications", true),
        prefs.getBoolean("skipCompleted", true), prefs.getStringSet("excludedCategories", emptySet()).orEmpty().toSet(),
        prefs.getStringSet("excludedSources", emptySet()).orEmpty().toSet()))
    val state = _state.asStateFlow()
    fun update(change: (UpdateOptions) -> UpdateOptions) {
        val next = change(_state.value).let { it.copy(hours = it.hours.coerceIn(-1, 720)) }
        val previous = _state.value
        prefs.edit().putInt("hours", next.hours).putBoolean("wifi", next.wifi)
            .putBoolean("unmetered", next.unmetered).putBoolean("charging", next.charging)
            .putBoolean("metadata", next.metadata).putBoolean("notifications", next.notifications)
            .putBoolean("skipCompleted", next.skipCompleted).putStringSet("excludedCategories", next.excludedCategories)
            .putStringSet("excludedSources", next.excludedSources).apply()
        _state.value = next
        if (previous.hours != next.hours || previous.wifi != next.wifi ||
            previous.unmetered != next.unmetered || previous.charging != next.charging) schedule(false)
    }

    private fun constraints(s: UpdateOptions): Constraints {
        val fallback = if (s.unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED
        return Constraints.Builder().apply {
            setRequiredNetworkType(fallback)
            if (s.wifi && Build.VERSION.SDK_INT >= 28) {
                val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                if (s.unmetered) request.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                setRequiredNetworkRequest(request.build(), fallback)
            }
            setRequiresCharging(s.charging)
        }.build()
    }

    fun schedule(startup: Boolean) {
        val s = state.value
        val work = WorkManager.getInstance(app)
        if (s.hours > 0) {
            work.cancelUniqueWork(STARTUP)
            val request = PeriodicWorkRequestBuilder<LibraryUpdateWorker>(s.hours.toLong(), TimeUnit.HOURS)
                .setConstraints(constraints(s)).setInitialDelay(s.hours.toLong(), TimeUnit.HOURS).build()
            work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            work.cancelUniqueWork(PERIODIC)
            if (s.hours == -1 && startup) {
                work.enqueueUniqueWork(STARTUP, ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<LibraryUpdateWorker>().setConstraints(constraints(s)).build())
            } else work.cancelUniqueWork(STARTUP)
        }
    }

    fun allowed(automatic: Boolean): Boolean {
        val s = state.value
        if (automatic && s.hours == 0) return false
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return (!s.wifi || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) &&
            (!s.unmetered || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) &&
            (!s.charging || app.getSystemService(BatteryManager::class.java)?.isCharging == true)
    }

    private companion object {
        const val PERIODIC = "sakura.library.periodic"
        const val STARTUP = "sakura.library.startup"
    }
}

data class LibraryUpdate(val pluginId: String, val path: String, val count: Int, val time: Long)

/** Local bounded journal; one event per successful check of a novel. */
class UpdateJournal(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "library_updates.json"))
    private val _events = MutableStateFlow(runCatching {
        val a = JSONArray(String(file.readFully(), Charsets.UTF_8))
        (0 until a.length()).mapNotNull { i -> runCatching {
            val o = a.getJSONObject(i)
            LibraryUpdate(o.getString("p"), o.getString("n"), o.getInt("c"), o.getLong("t"))
        }.getOrNull() }.filter { it.count > 0 }.take(1000)
    }.getOrDefault(emptyList()))
    val events = _events.asStateFlow()
    @Synchronized fun record(item: LibraryItem, count: Int) = synchronized(RepositorySnapshot.monitor) {
        if (count <= 0) return@synchronized
        val next = (listOf(LibraryUpdate(item.pluginId, item.path, count, System.currentTimeMillis())) + _events.value).take(1000)
        val a = JSONArray()
        next.forEach { a.put(JSONObject().put("p", it.pluginId).put("n", it.path).put("c", it.count).put("t", it.time)) }
        val out = file.startWrite()
        try {
            out.write(a.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
            _events.value = next
        } catch (e: Exception) { file.failWrite(out); throw e }
    }
}

/** WorkManager constructs this class; dependencies are resolved after Application starts Koin. */
class LibraryUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val koin = GlobalContext.get()
        val prefs = koin.get<UpdatePrefs>()
        if (prefs.state.value.hours == 0) return@withContext Result.success()
        val downloads = koin.get<ChapterDownloads>()
        fun allowed() = prefs.allowed(true) && downloads.allowUpdate()
        if (!allowed()) return@withContext if (runAttemptCount < 2) Result.retry() else Result.success()
        try {
            val items = koin.get<LibraryRepository>().state.value.items
            val result = koin.get<NovelLoader>().checkUpdates(items, ::allowed, automatic = true) { _, _ -> }
            if (result.failed == 0 || result.checked > 0) Result.success()
            else if (runAttemptCount < 2) Result.retry()
            else Result.failure()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            AppLog.w("update", "Background update interrupted: ${e.javaClass.simpleName}")
            if (prefs.state.value.hours == 0) Result.success()
            else if (runAttemptCount < 2) Result.retry()
            else Result.failure()
        }
    }
}
