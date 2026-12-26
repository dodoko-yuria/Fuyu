package dev.sakura.app.data

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Bounded local diagnostic logs. Omit exception messages (which can contain URLs, tokens or text). */
object CrashJournal {
    private val installed = AtomicBoolean(false)
    private val handling = AtomicBoolean(false)
    private fun dir(context: Context) = File(context.noBackupFilesDir, "crashes")
    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val base = context
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (handling.compareAndSet(false, true)) runCatching { save(base, error) }
            } finally {
                if (previous != null) previous.uncaughtException(thread, error)
                else {
                    Process.killProcess(Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }
        }
    }
    private fun save(context: Context, error: Throwable) {
        val folder = dir(context).apply { mkdirs() }
        val time = System.currentTimeMillis()
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        val report = buildString {
            appendLine(java.time.Instant.ofEpochMilli(time).toString())
            appendLine("Sakura ${version ?: "?"}; Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            var current: Throwable? = error
            var causes = 0
            val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
            while (current != null && causes < 12 && visited.add(current)) {
                val value = current ?: break
                if (causes++ > 0) append("Caused by: ")
                appendLine(value.javaClass.name)
                value.stackTrace.take(160).forEach { appendLine("    at $it") }
                current = value.cause
            }
        }.take(120_000)
        val file = AtomicFile(File(folder, "$time-${Process.myPid()}.txt"))
        val out = file.startWrite()
        try {
            out.write(report.toByteArray(Charsets.UTF_8)); file.finishWrite(out)
        } catch (e: Throwable) { file.failWrite(out); throw e }
        folder.listFiles()?.filter { it.isFile && it.extension == "txt" }?.sortedByDescending { it.name }?.drop(5)?.forEach { it.delete() }
    }
    fun read(context: Context): List<String> = dir(context).listFiles().orEmpty().filter { it.isFile && it.extension == "txt" }
        .sortedByDescending { it.name }.take(5).mapNotNull { runCatching { it.readText().take(120_000) }.getOrNull() }
    fun clear(context: Context) {
        dir(context).listFiles().orEmpty().filter { it.isFile }.forEach { it.delete() }
    }
}
