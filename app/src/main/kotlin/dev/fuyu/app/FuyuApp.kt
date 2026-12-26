package dev.fuyu.app

import android.app.Application
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.manga.MangaRepository
import dev.fuyu.app.manga.MangaViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

class FuyuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        UiLanguage.init(this)
        startKoin {
            androidContext(this@FuyuApp)
            modules(module {
                single { AppThemePrefs(androidContext()) }
                single { MangaRepository(androidContext()) }
                viewModelOf(::MangaViewModel)
            })
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLanguage.init(this)
    }
}
