// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DownloadPartialTest {
    @Test fun resumesOnlyIntactPagesAcrossReorderingAndChanges() {
        val root = java.nio.file.Files.createTempDirectory("partial-test").toFile()
        try {
            val source = File(root, "source").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val directory = File(root, "partial")
            val a = downloadPageIdentity(1, "/a")
            val b = downloadPageIdentity(2, "/b")
            val first = DownloadPartial(directory, "chapter")
            first.add(a, source, "png")
            first.add(b, source, "png")
            val resumed = DownloadPartial(directory, "chapter")
            assertNotNull(resumed.verified(b))
            assertNotNull(resumed.verified(a))
            assertNull(resumed.verified(downloadPageIdentity(2, "/changed")))
            resumed.verified(a)!!.writeBytes(byteArrayOf(9))
            assertNull(resumed.verified(a))
            assertNotNull(resumed.verified(b))
            assertNull(DownloadPartial(directory, "other-format").verified(b))
        } finally { root.deleteRecursively() }
    }
}
