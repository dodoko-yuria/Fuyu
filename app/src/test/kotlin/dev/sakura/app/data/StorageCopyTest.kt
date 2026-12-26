package dev.sakura.app.data

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

class StorageCopyTest {
    private class Storage : DownloadStorage {
        val files = linkedMapOf<String, ByteArray>()
        var reads = 0
        var corruptWrites = false
        override fun names() = files.keys.toList()
        override fun exists(name: String) = name in files
        override fun size(name: String) = files[name]?.size?.toLong() ?: 0L
        override fun input(name: String): InputStream {
            reads++
            return files.getValue(name).inputStream()
        }
        override fun writeNew(name: String, writer: (OutputStream) -> Unit) {
            check(name !in files)
            val output = ByteArrayOutputStream()
            writer(output)
            files[name] = if (corruptWrites) byteArrayOf(0) else output.toByteArray()
        }
        override fun replace(name: String, writer: (OutputStream) -> Unit) = error("Unexpected replacement")
        override fun delete(name: String) { files.remove(name) }
    }

    @Test fun copiesWithOneSourceReadAndVerifiesRetainedBytes() {
        val source = Storage().apply { files["chapter"] = "Example text".toByteArray() }
        val destination = Storage()
        val created = mutableListOf<String>()
        copyVerified(source, destination, "chapter", created::add)
        assertArrayEquals(source.files["chapter"], destination.files["chapter"])
        assertEquals(1, source.reads)
        assertEquals(1, destination.reads)
        assertEquals(listOf("chapter"), created)
    }

    @Test fun rejectsConflictingDestinationWithoutChangingIt() {
        val source = Storage().apply { files["chapter"] = byteArrayOf(1) }
        val destination = Storage().apply { files["chapter"] = byteArrayOf(2) }
        assertThrows(IllegalStateException::class.java) {
            copyVerified(source, destination, "chapter") { fail("Existing file registered as new") }
        }
        assertArrayEquals(byteArrayOf(2), destination.files["chapter"])
    }

    @Test fun corruptCopyIsRegisteredForRollbackBeforeVerificationFails() {
        val source = Storage().apply { files["chapter"] = byteArrayOf(1) }
        val destination = Storage().apply { corruptWrites = true }
        val created = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) { copyVerified(source, destination, "chapter", created::add) }
        assertEquals(listOf("chapter"), created)
    }
}
