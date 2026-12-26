package dev.fuyu.app.domain.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationRulesTest {

    @Test
    fun normalizesDuplicateUnknownAndMissingTabIds() {
        assertEquals(
            listOf(
                MainTabIds.SETTINGS,
                MainTabIds.LIBRARY,
                MainTabIds.HISTORY,
                MainTabIds.FEED,
                MainTabIds.SOURCES,
            ),
            NavigationRules.normalizeTabOrder(
                listOf(MainTabIds.SETTINGS, "removed", MainTabIds.LIBRARY, MainTabIds.SETTINGS),
            ),
        )
    }

    @Test
    fun unavailableStartupTabFallsBackToLibrary() {
        assertEquals(
            MainTabIds.LIBRARY,
            NavigationRules.resolveStartupTab(MainTabIds.HISTORY, MainTabIds.availableNow),
        )
    }

    @Test
    fun selectedTabIsPreservedByIdWhenOrderChanges() {
        val moved = NavigationRules.moveTab(MainTabIds.stableOrder, MainTabIds.SETTINGS, -4)

        assertEquals(MainTabIds.SETTINGS, moved.first())
        assertEquals(
            MainTabIds.SETTINGS,
            NavigationRules.resolveSelectedTab(
                selectedId = MainTabIds.SETTINGS,
                orderedIds = moved,
                availableIds = MainTabIds.availableNow,
            ),
        )
    }

    @Test
    fun unavailableSelectionFallsBackToAvailableLibrary() {
        assertEquals(
            MainTabIds.LIBRARY,
            NavigationRules.resolveSelectedTab(
                selectedId = MainTabIds.FEED,
                orderedIds = MainTabIds.stableOrder,
                availableIds = MainTabIds.availableNow,
            ),
        )
    }
}
