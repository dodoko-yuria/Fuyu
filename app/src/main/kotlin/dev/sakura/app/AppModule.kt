package dev.sakura.app

import dev.sakura.app.manga.MangaViewModel
import dev.sakura.app.data.AppThemePrefs
import dev.sakura.app.data.BackupManager
import dev.sakura.app.data.BookmarkRepository
import dev.sakura.app.data.CategoryRepository
import dev.sakura.app.data.ChapterDownloads
import dev.sakura.app.data.ChapterTranslator
import dev.sakura.app.data.Notifier
import dev.sakura.app.data.TranslationCache
import dev.sakura.app.data.TranslationPrefs
import dev.sakura.app.data.TranslationQueue
import dev.sakura.app.data.NovelLoader
import dev.sakura.app.data.HistoryRepository
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.NovelDownloadStorage
import dev.sakura.app.data.NovelCache
import dev.sakura.app.data.NovelPrefs
import dev.sakura.app.data.OverridesRepository
import dev.sakura.app.data.PositionRepository
import dev.sakura.app.data.ReaderPrefs
import dev.sakura.app.data.SourcePrefs
import dev.sakura.app.data.SourceRepos
import dev.sakura.app.ui.browse.BrowseViewModel
import dev.sakura.app.ui.edit.EditViewModel
import dev.sakura.app.ui.history.HistoryViewModel
import dev.sakura.app.ui.feed.FeedViewModel
import dev.sakura.app.ui.search.GlobalSearchViewModel
import dev.sakura.app.ui.library.LibraryViewModel
import dev.sakura.app.ui.novel.NovelViewModel
import dev.sakura.app.ui.plugins.PluginsViewModel
import dev.sakura.app.ui.reader.ReaderViewModel
import dev.sakura.app.ui.settings.BackupViewModel
import dev.sakura.app.ui.settings.DownloadsViewModel
import dev.sakura.app.ui.settings.SettingsHubViewModel
import dev.sakura.app.ui.settings.LibrarySettingsViewModel
import dev.sakura.app.ui.settings.ReaderAppearanceViewModel
import dev.sakura.app.ui.translation.TranslationUiViewModel
import dev.sakura.app.ui.settings.ThemeViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val appModule = module {
    single { dev.sakura.app.manga.MangaRepository(androidContext()) }
    viewModelOf(::MangaViewModel)
    single { NovelCache(androidContext()) }
    single { dev.sakura.app.data.ReadingCounts(get(), get(), get(), get()) }
    single { dev.sakura.app.data.NovelLinkResolver(get(), get(), get(), get(), get()) }
    single { dev.sakura.app.data.SearchHistory(androidContext()) }
    single { ReaderPrefs(androidContext()) }
    single { dev.sakura.app.data.ReadingStats(androidContext()) }
    single { dev.sakura.app.data.LocalBookRevisionState(get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    single { dev.sakura.app.data.LocalNovelImporter(androidContext(), get(), get(), get(), get()) }
    single { dev.sakura.app.data.LocalBookDeletion(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    single { AppThemePrefs(androidContext()) }
    single { BackupManager(androidContext(), get()) }
    single { SourcePrefs(androidContext()) }
    single { SourceRepos(androidContext()) }
    single { BookmarkRepository(androidContext()) }
    single { NovelDownloadStorage(androidContext(), get(), get(), get()) }
    single { dev.sakura.app.data.OperationHistory(androidContext()) }
    single { ChapterDownloads(androidContext(), get(), get(), get(), get()) }
    single { CategoryRepository(androidContext()) }
    single { Notifier(androidContext(), get()) }
    single { TranslationPrefs(androidContext()) }
    single { TranslationCache(androidContext(), get(), get(), get(), get()) }
    single { ChapterTranslator(get()) }
    single { TranslationQueue(get(), get(), get(), get(), get(), get(), get()) }
    single { dev.sakura.app.data.UpdatePrefs(androidContext()) }
    single { dev.sakura.app.data.UpdateJournal(androidContext()) }
    single { dev.sakura.app.data.RecommendationPrefs(androidContext()) }
    single { dev.sakura.app.data.RecommendationRepository(androidContext(), get()) }
    single { dev.sakura.app.data.RecommendationAvailability(get(), get()) }
    single { NovelLoader(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    single { NovelPrefs(androidContext()) }
    single { LibraryRepository(androidContext(), get()) }
    single { HistoryRepository(androidContext(), get()) }
    single { PositionRepository(androidContext()) }
    single { OverridesRepository(androidContext()) }
    viewModelOf(::HistoryViewModel)
    viewModelOf(::FeedViewModel)
    viewModelOf(::GlobalSearchViewModel)
    viewModelOf(::EditViewModel)
    viewModelOf(::LibraryViewModel)
    viewModelOf(::PluginsViewModel)
    viewModelOf(::BrowseViewModel)
    viewModelOf(::NovelViewModel)
    viewModelOf(::ReaderViewModel)
    viewModelOf(::ReaderAppearanceViewModel)
    viewModelOf(::ThemeViewModel)
    viewModelOf(::BackupViewModel)
    viewModelOf(::DownloadsViewModel)
    viewModelOf(::SettingsHubViewModel)
    viewModelOf(::TranslationUiViewModel)
    viewModelOf(::LibrarySettingsViewModel)
}
