package dev.fuyu.app

import android.app.Application
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.manga.MangaRepository
import dev.fuyu.app.manga.MangaViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.module

class FuyuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        UiLanguage.init(this)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                getSharedPreferences("fuyu_crash", MODE_PRIVATE).edit()
                    .putString("last", android.util.Log.getStackTraceString(error).take(64_000)).commit()
            }
            previousHandler?.uncaughtException(thread, error)
        }
        dev.fuyu.app.manga.MangaUpdateScheduler.schedule(this,
            dev.fuyu.app.manga.MangaReaderPreferences(this).get(), startup = true)
        startKoin {
            androidContext(this@FuyuApp)
            modules(module {
                single { AppThemePrefs(androidContext()) }
                single { MangaRepository(androidContext()) }
                viewModel { MangaViewModel(get()) }
            })
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLanguage.init(this)
    }
}
