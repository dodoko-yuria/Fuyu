// SPDX-License-Identifier: GPL-3.0-only
// Periodic backup workflow adapted from Kotatsu-Redo's periodic backup module.
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.context.GlobalContext
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class PeriodicBackupSettings(val enabled: Boolean = false, val tree: String? = null,
    val days: Int = 7, val keep: Int = 3, val lastRun: Long = 0, val lastSuccess: Boolean = false)

internal class PeriodicBackup(private val context: Context, private val backup: MangaBackup) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val prefs = app.roomPreferences("fuyu_periodic_backup")
    private fun owned(): List<String> = runCatching {
        val a = JSONArray(prefs.getString("owned", "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())
    fun settings() = PeriodicBackupSettings(prefs.getBoolean("enabled", false), prefs.getString("tree", null),
        prefs.getInt("days", 7).takeIf { it in listOf(1, 7, 30) } ?: 7, prefs.getInt("keep", 3).coerceIn(1, 10),
        prefs.getLong("lastRun", 0), prefs.getBoolean("success", false))

    fun selectTree(uri: Uri) {
        require(DocumentsContract.isTreeUri(uri))
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val root = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        require(resolver.query(root, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
            it.moveToFirst() && it.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
        } == true)
        prefs.edit().putString("tree", uri.toString()).apply()
    }
    fun configure(enabled: Boolean, days: Int, keep: Int) {
        require(days in listOf(1, 7, 30) && keep in 1..10)
        require(!enabled || settings().tree != null)
        prefs.edit().putBoolean("enabled", enabled).putInt("days", days).putInt("keep", keep).apply()
        schedule(replace = true)
    }
    fun schedule(replace: Boolean = false) {
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        val s = settings()
        if (!s.enabled) { scheduler.cancel(JOB); return }
        if (!replace && scheduler.getPendingJob(JOB) != null) return
        val info = JobInfo.Builder(JOB, ComponentName(app, PeriodicBackupJob::class.java))
            .setPersisted(true).setPeriodic(TimeUnit.DAYS.toMillis(s.days.toLong())).build()
        runCatching { scheduler.schedule(info) }
    }
    private fun writeOwned(items: List<String>) { check(prefs.edit().putString("owned", JSONArray(items).toString()).commit()) }
    private fun sameTree(uri: Uri, tree: Uri): Boolean = runCatching {
        uri.authority == tree.authority && DocumentsContract.getTreeDocumentId(uri) == DocumentsContract.getTreeDocumentId(tree)
    }.getOrDefault(false)
    suspend fun run(): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            var created: Uri? = null
            try {
                val s = settings()
                val tree = Uri.parse(requireNotNull(s.tree))
                val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val bytes = backup.export().toByteArray(Charsets.UTF_8)
                require(bytes.size <= LIMIT)
                backup.validate(bytes.toString(Charsets.UTF_8))
                val name = "Fuyu-auto-${System.currentTimeMillis()}-${UUID.randomUUID()}.json"
                val target = DocumentsContract.createDocument(resolver, root, "application/json", name) ?: error("Cannot create backup")
                require(sameTree(target, tree) && target.toString() !in owned())
                created = target
                requireNotNull(resolver.openOutputStream(target, "wt")).use { it.write(bytes) }
                val output = ByteArrayOutputStream()
                val job = currentCoroutineContext()[Job]
                requireNotNull(resolver.openInputStream(target)).use { copyLimited(it, output, LIMIT.toLong()) { job?.isActive != false } }
                val actual = output.toByteArray()
                require(MessageDigest.getInstance("SHA-256").digest(bytes).contentEquals(MessageDigest.getInstance("SHA-256").digest(actual)))
                backup.validate(actual.toString(Charsets.UTF_8))
                val all = listOf(target.toString()) + owned()
                writeOwned(all)
                created = null
                val retained = all.toMutableList()
                for (old in all.drop(s.keep)) {
                    val uri = Uri.parse(old)
                    // Never delete files discovered by scanning a user folder.
                    if (runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)) retained.remove(old)
                }
                writeOwned(retained)
                prefs.edit().putLong("lastRun", System.currentTimeMillis()).putBoolean("success", true).apply()
                true
            } catch (e: CancellationException) {
                created?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                throw e
            } catch (_: Exception) {
                created?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                prefs.edit().putLong("lastRun", System.currentTimeMillis()).putBoolean("success", false).apply()
                false
            }
        }
    }
    companion object {
        private const val JOB = 84303
        private const val LIMIT = 64 * 1024 * 1024
        private val lock = Mutex()
    }
}

class PeriodicBackupJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            val result = try { GlobalContext.get().get<MangaRepository>().periodicBackup.run() }
                catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            if (isActive) jobFinished(params, !result)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
