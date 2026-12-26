package dev.fuyu.app.di

import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.CategoryRepository
import dev.fuyu.app.data.FuyuDatabase
import dev.fuyu.app.ui.model.LibraryViewModel
import dev.fuyu.app.ui.model.MainViewModel
import dev.fuyu.app.ui.model.SettingsViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val appModule = module {
    single { AppThemePrefs(androidContext()) }
    single { FuyuDatabase(androidContext()) }
    single { CategoryRepository(get()) }
    viewModelOf(::MainViewModel)
    viewModelOf(::LibraryViewModel)
    viewModelOf(::SettingsViewModel)
}
