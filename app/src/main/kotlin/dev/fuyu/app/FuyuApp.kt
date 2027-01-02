package dev.fuyu.app

import android.app.Application
import dev.fuyu.app.data.AppPreferences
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
        AppPreferences.initialize(this)
        UiLanguage.init(this)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                dev.fuyu.app.manga.CrashJournal.append(this, error)
            }
            previousHandler?.uncaughtException(thread, error)
        }
        dev.fuyu.app.manga.MangaUpdateScheduler.schedule(this,
            dev.fuyu.app.manga.MangaReaderPreferences(this).get(), startup = true)
        dev.fuyu.app.manga.DownloadCleanupScheduler.schedule(this,
            dev.fuyu.app.manga.MangaReaderPreferences(this).get().autoCleanup)
        startKoin {
            androidContext(this@FuyuApp)
            modules(module {
                single { AppThemePrefs(androidContext()) }
                single { MangaRepository(androidContext()) }
                viewModel { MangaViewModel(get()) }
            })
        }
        val repository = org.koin.core.context.GlobalContext.get().get<MangaRepository>()
        repository.newSources
        dev.fuyu.app.manga.RecommendationScheduler.schedule(this, repository.recommendationPreferences.state.value.notifications, startup = true)
        repository.periodicBackup.schedule()
        dev.fuyu.app.widget.WidgetUpdater.observe(this, repository)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLanguage.init(this)
    }
}
