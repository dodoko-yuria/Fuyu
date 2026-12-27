// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test

class FullUiDataTest {
    private val base = ShelfEntry("source", 1, "/one", "https://example.invalid/one", "Title", null, null,
        emptySet(), true, 0, chapterCount = 2)

    @Test fun readAndPublicationStatusAreIndependent() {
        val prefs = ReaderPreferences(skipRead = false, skipCompleted = true)
        val read = base.copy(completedChapters = setOf(1, 2), publicationState = "ONGOING")
        val finished = base.copy(completedChapters = setOf(1), publicationState = "FINISHED")
        assertTrue(eligibleForUpdate(read, prefs))
        assertFalse(eligibleForUpdate(finished, prefs))
        assertTrue(eligibleForUpdate(base, prefs))
        assertFalse(eligibleForUpdate(read, prefs.copy(skipRead = true)))
        assertTrue(eligibleForUpdate(finished, prefs.copy(skipCompleted = false)))
        assertFalse(ReaderPreferences().skipCompleted)
    }

    @Test fun diagnosticRedactionRemovesCredentialsAndPrivateParameters() {
        val raw = "GET https://user:pass@example.org/path?session=secret#frag\n" +
            "Authorization: Bearer abc123\nCookie: sid=secret; other=private\n" +
            "email=user@example.org\n\"password\":\"secret\""
        val clean = sanitizeDiagnostic(raw)
        for (secret in listOf("user:pass", "session=secret", "abc123", "sid=secret", "other=private",
            "user@example.org", "\"secret\"")) assertFalse(clean.contains(secret))
        assertTrue(clean.contains("example.org/path"))
    }
}
