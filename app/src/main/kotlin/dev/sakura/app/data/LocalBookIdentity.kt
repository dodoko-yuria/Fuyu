package dev.sakura.app.data

import org.jsoup.nodes.Document
import java.util.UUID

/** An embedded book identifier is independent of the file hash and Sakura's library key. */
internal object LocalBookIdentity {
    private val pattern = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    fun canonical(raw: String?): String? {
        var value = raw?.trim() ?: return null
        if (value.startsWith("urn:uuid:", ignoreCase = true)) value = value.substring(9)
        if (!pattern.matches(value)) return null
        return UUID.fromString(value).toString().takeUnless { it == "00000000-0000-0000-0000-000000000000" }
    }

    /** Prefer the OPF package identifier; otherwise accept one unambiguous UUID in metadata. */
    fun fromEpub(document: Document): String? {
        val pkg = document.getAllElements().firstOrNull { it.tagName().substringAfter(':') == "package" }
            ?: return null
        val metadata = pkg.children().firstOrNull { it.tagName().substringAfter(':') == "metadata" }
            ?: return null
        val identifiers = metadata.children().filter { it.tagName().substringAfter(':') == "identifier" }
        val primaryRef = pkg.attr("unique-identifier")
        if (primaryRef.isNotBlank()) {
            val primary = identifiers.filter { it.id() == primaryRef }
            if (primary.size > 1) return null
            canonical(primary.singleOrNull()?.text())?.let { return it }
        }
        return identifiers.mapNotNull { canonical(it.text()) }.distinct().singleOrNull()
    }
}
