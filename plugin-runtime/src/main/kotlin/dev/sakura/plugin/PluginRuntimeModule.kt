package dev.sakura.plugin

import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.util.concurrent.TimeUnit

val pluginRuntimeModule = module {
    single { SourceNetwork(androidContext()) }
    single {
        get<SourceNetwork>().client(OkHttpClient.Builder()
            .cookieJar(WebViewCookieJar())
            .callTimeout(60, TimeUnit.SECONDS)
        )
    }
    single { HttpBridge(get()) }
    single { PluginStorage(androidContext()) }
    single { JsAssets(androidContext()) }
    single { PluginRepository(androidContext(), get(), get(), get()) }
}
