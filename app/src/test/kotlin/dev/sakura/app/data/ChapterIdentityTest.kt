package dev.sakura.app.data

import dev.sakura.plugin.ChapterIdentity
import dev.sakura.plugin.ChapterItem
import org.junit.Assert.*
import org.junit.Test

class ChapterIdentityTest {
    private fun chapter(branch: String) = ChapterItem("Chapter", "/same", null, 1.0, branch)

    @Test fun separatesCollidingBranchesAndPreservesLegacyOwnerAcrossReordering() {
        val first = ChapterIdentity.distinct(listOf(chapter("A"), chapter("B")), emptyList(), "B")
        assertEquals("/same", first.first { it.scanlator == "B" }.path)
        assertEquals(2, first.map { it.path }.toSet().size)
        val second = ChapterIdentity.distinct(listOf(chapter("B"), chapter("A")), first, "A")
        assertEquals(first.associate { it.scanlator to it.path }, second.associate { it.scanlator to it.path })
        assertTrue(second.all { ChapterIdentity.sourcePath(it.path) == "/same" })
    }

    @Test fun removingLegacyBranchDoesNotAssignItsHistoryToRemainingBranch() {
        val first = ChapterIdentity.distinct(listOf(chapter("A"), chapter("B")), emptyList(), "A")
        val second = ChapterIdentity.distinct(listOf(chapter("B")), first, "B")
        assertEquals(first.first { it.scanlator == "B" }.path, second.single().path)
        assertNotEquals("/same", second.single().path)
    }
}
