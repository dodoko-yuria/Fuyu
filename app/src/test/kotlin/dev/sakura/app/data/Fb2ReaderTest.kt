package dev.sakura.app.data

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class Fb2ReaderTest {
    @Test fun streamsNestedSectionsInReadingOrder() {
        val directory = Files.createTempDirectory("sakura-fb2").toFile()
        val chapters = mutableListOf<String>()
        try {
            val xml = """<?xml version="1.0"?>
                <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
                  <description><title-info><book-title>Book</book-title>
                    <author><first-name>First</first-name><last-name>Last</last-name></author>
                  </title-info></description>
                  <body><p>Introduction</p><section><title><p>Parent</p></title><p>Before</p>
                    <section><title><p>Child</p></title><p>Nested</p></section><p>After</p>
                  </section></body>
                </FictionBook>"""
            val metadata = Fb2Reader.read(xml.byteInputStream(), directory, { _, _ -> error("No image expected") },
                { it }, { _, html -> chapters.add(org.jsoup.Jsoup.parseBodyFragment(html).text()) })
            assertEquals("Book", metadata.title)
            assertEquals("First Last", metadata.author)
            assertEquals(listOf("Introduction", "Parent Before", "Child Nested", "After"), chapters)
            assertFalse(directory.resolve("_fb2").exists())
        } finally { directory.deleteRecursively() }
    }

    @Test fun readsOnlyDocumentInfoUuid() {
        val directory = Files.createTempDirectory("sakura-fb2-id").toFile()
        try {
            val xml = """<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
                <description><title-info><book-title>Book</book-title><id>987e6543-e21b-43d2-a123-426614174001</id></title-info>
                <document-info><id>URN:UUID:123E4567-E89B-42D3-A456-426614174000</id></document-info></description>
                <body><section><p>Text</p></section></body></FictionBook>"""
            val metadata = Fb2Reader.read(xml.byteInputStream(), directory, { _, _ -> null }, { it }, { _, _ -> })
            assertEquals("123e4567-e89b-42d3-a456-426614174000", metadata.bookUuid)
            assertEquals("Book", metadata.title)
            val invalid = xml.replace("URN:UUID:123E4567-E89B-42D3-A456-426614174000", "not-a-uuid")
            assertNull(Fb2Reader.read(invalid.byteInputStream(), directory, { _, _ -> null }, { it }, { _, _ -> }).bookUuid)
            val duplicate = xml.replace("</document-info>", "<id>987e6543-e21b-43d2-a123-426614174001</id></document-info>")
            assertNull(Fb2Reader.read(duplicate.byteInputStream(), directory, { _, _ -> null }, { it }, { _, _ -> }).bookUuid)
        } finally { directory.deleteRecursively() }
    }

    @Test fun refusesEntityDeclarationsBeforeExpandingThem() {
        val directory = Files.createTempDirectory("sakura-fb2").toFile()
        try {
            val xml = """<!DOCTYPE FictionBook [<!ENTITY x "expanded">]><FictionBook><body><p>&x;</p></body></FictionBook>"""
            assertThrows(org.xml.sax.SAXException::class.java) {
                Fb2Reader.read(xml.byteInputStream(), directory, { _, _ -> null }, { it }, { _, _ -> fail("DTD parsed") })
            }
        } finally { directory.deleteRecursively() }
    }
}
