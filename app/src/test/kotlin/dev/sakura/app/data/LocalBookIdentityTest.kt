package dev.sakura.app.data

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.junit.Assert.*
import org.junit.Test

class LocalBookIdentityTest {
    private val first = "123e4567-e89b-42d3-a456-426614174000"
    private val second = "987e6543-e21b-43d2-a123-426614174001"

    private fun opf(primary: String, identifiers: String) = Jsoup.parse(
        """<package xmlns:dc="http://purl.org/dc/elements/1.1/" unique-identifier="$primary"><metadata>$identifiers</metadata></package>""",
        "", Parser.xmlParser(),
    )

    @Test fun canonicalUuidRejectsMalformedAndNilValues() {
        assertEquals(first, LocalBookIdentity.canonical(" URN:UUID:${first.uppercase()} "))
        assertEquals(first, LocalBookIdentity.canonical(first))
        assertNull(LocalBookIdentity.canonical("1-1-1-1-1"))
        assertNull(LocalBookIdentity.canonical("9781234567890"))
        assertNull(LocalBookIdentity.canonical("00000000-0000-0000-0000-000000000000"))
        assertNull(LocalBookIdentity.canonical(null))
    }

    @Test fun primaryIdentifierTakesPrecedenceOverOtherUuids() {
        val document = opf("book", """<dc:identifier id="other">$second</dc:identifier><dc:identifier id="book">urn:uuid:$first</dc:identifier>""")
        assertEquals(first, LocalBookIdentity.fromEpub(document))
    }

    @Test fun acceptsOnlyAnUnambiguousUuidFallback() {
        assertEquals(first, LocalBookIdentity.fromEpub(opf("isbn", """<dc:identifier id="isbn">9781234567890</dc:identifier><dc:identifier>$first</dc:identifier>""")))
        assertNull(LocalBookIdentity.fromEpub(opf("", """<dc:identifier>$first</dc:identifier><dc:identifier>$second</dc:identifier>""")))
        assertNull(LocalBookIdentity.fromEpub(opf("book", """<dc:identifier id="book">$first</dc:identifier><dc:identifier id="book">$second</dc:identifier>""")))
    }
}
