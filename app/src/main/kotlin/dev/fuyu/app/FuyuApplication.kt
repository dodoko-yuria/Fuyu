package dev.fuyu.app

import android.app.Application
import dev.fuyu.app.di.appModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class FuyuApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@FuyuApplication)
            modules(appModule)
        }
    }
}
