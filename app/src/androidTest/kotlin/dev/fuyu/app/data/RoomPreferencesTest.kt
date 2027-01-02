// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class RoomPreferencesTest {
    private class IsolatedContext(base: Context) : ContextWrapper(base), ScopedRoomPreferencesContext {
        override val roomPreferencePrefix = "room-preferences-test-${UUID.randomUUID()}:"
        override fun getApplicationContext(): Context = this
    }

    @Test
    fun sharedPreferencesContractAndConcurrentWrites() {
        val context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val preferences = context.roomPreferences("values")
        val notifications = mutableListOf<String?>()
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            notifications += key
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)

        assertTrue(
            preferences.edit()
                .putString("string", "value")
                .putBoolean("boolean", true)
                .putInt("int", 7)
                .putLong("long", 9L)
                .putFloat("float", 1.5f)
                .putStringSet("set", setOf("a", "b"))
                .commit(),
        )
        assertEquals("value", preferences.getString("string", null))
        assertTrue(preferences.getBoolean("boolean", false))
        assertEquals(7, preferences.getInt("int", 0))
        assertEquals(9L, preferences.getLong("long", 0L))
        assertEquals(1.5f, preferences.getFloat("float", 0f))
        assertEquals(setOf("a", "b"), preferences.getStringSet("set", emptySet()))
        @Suppress("UNCHECKED_CAST")
        (preferences.getStringSet("set", emptySet()) as MutableSet<String>).add("outside")
        assertEquals(setOf("a", "b"), preferences.getStringSet("set", emptySet()))
        assertTrue(notifications.containsAll(listOf("string", "boolean", "int", "long", "float", "set")))
        preferences.unregisterOnSharedPreferenceChangeListener(listener)

        val start = CountDownLatch(1)
        val workers = (0 until 32).map { value ->
            thread(start = true) {
                start.await()
                preferences.edit().putInt("race", value).commit()
            }
        }
        start.countDown()
        workers.forEach { it.join() }
        assertTrue(AppPreferences.awaitWrites())
        val inMemory = preferences.getInt("race", -1)
        val persisted = runBlocking(Dispatchers.IO) {
            AppPreferences.database(context).preferences().all()
                .single { it.scope == context.roomPreferencePrefix + "values" && it.key == "race" }
        }
        assertEquals(inMemory, persisted.value.toInt())

        preferences.edit().clear().commit()
        assertTrue(preferences.getAll().isEmpty())
        assertFalse(preferences.contains("race"))
        AppPreferences.clearScopedDataForTests(context)
    }
}
