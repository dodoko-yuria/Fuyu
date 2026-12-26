package dev.sakura.app

import android.app.Application
import kotlinx.coroutines.launch
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.pluginRuntimeModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class SakuraApp : Application(), coil3.SingletonImageLoader.Factory {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        runCatching { dev.sakura.app.data.CrashJournal.install(base) }
        dev.sakura.app.data.BackupManager(base).applyPending()
    }

    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context).components {
            add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = {
                dev.sakura.plugin.SourceNetwork(context).client(dev.sakura.app.data.SourceImages.configure(okhttp3.OkHttpClient.Builder()))
            }))
        }.build()

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLanguage.init(this)
    }

    override fun onCreate() {
        super.onCreate()
        // Obsolete reading-time estimates are not reading history or actual reading statistics.
        runCatching { android.util.AtomicFile(java.io.File(filesDir, "reading_metrics.json")).delete() }
        UiLanguage.init(this)
        AppLog.init(this)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        AppLog.i("app", "Starting Sakura $version, Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        val koin = startKoin { androidContext(this@SakuraApp); modules(pluginRuntimeModule, appModule) }.koin
        if (java.io.File(noBackupFilesDir, "local_imports").listFiles().orEmpty().any { it.extension == "json" }) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
                koin.get<dev.sakura.app.data.LocalNovelImporter>().recoverImports()
            }
        }
        dev.sakura.app.data.BackupManager(this).cleanOldStaging()
    }
}
