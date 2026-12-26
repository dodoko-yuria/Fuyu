package dev.sakura.app

import android.app.Application
import android.content.res.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.pluginRuntimeModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class SakuraApp : Application(), SingletonImageLoader.Factory {
    override fun newImageLoader(context: coil3.PlatformContext): ImageLoader =
        ImageLoader.Builder(context).components {
            add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = {
                dev.sakura.plugin.SourceNetwork(context).client(dev.sakura.app.data.SourceImages.configure(okhttp3.OkHttpClient.Builder()))
            }))
        }.build()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLanguage.init(this)
    }

    override fun onCreate() {
        super.onCreate()
        UiLanguage.init(this)
        AppLog.init(this)
        startKoin { androidContext(this@SakuraApp); modules(pluginRuntimeModule, appModule) }
    }
}
