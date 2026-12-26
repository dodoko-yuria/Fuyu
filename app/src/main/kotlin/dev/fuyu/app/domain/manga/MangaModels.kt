package dev.fuyu.app.domain.manga

import java.io.InputStream

@JvmInline
value class SourceId(val value: String) {
    init {
        require(value.isNotBlank())
    }
}

@JvmInline
value class MangaId(val value: String) {
    init {
        require(value.isNotBlank())
    }
}

@JvmInline
value class ChapterId(val value: String) {
    init {
        require(value.isNotBlank())
    }
}

@JvmInline
value class PageId(val value: String) {
    init {
        require(value.isNotBlank())
    }
}

enum class SourceKind {
    LOCAL,
    REMOTE,
    TEST,
}

enum class SourceCapability {
    CATALOG,
    CHAPTERS,
    PAGES,
}

enum class MangaStatus {
    UNKNOWN,
    ONGOING,
    COMPLETED,
    HIATUS,
    CANCELLED,
}

data class Source(
    val id: SourceId,
    val name: String,
    val language: String?,
    val kind: SourceKind,
    val capabilities: Set<SourceCapability>,
    val enabled: Boolean = true,
)

data class MangaIdentity(
    val sourceId: SourceId,
    val sourceKey: String,
) {
    init {
        require(sourceKey.isNotBlank())
    }
}

data class Manga(
    val id: MangaId,
    val sourceId: SourceId,
    val sourceKey: String,
    val title: String,
    val coverReference: String? = null,
    val description: String? = null,
    val authors: List<String> = emptyList(),
    val status: MangaStatus = MangaStatus.UNKNOWN,
    val tags: List<String> = emptyList(),
) {
    val identity: MangaIdentity get() = MangaIdentity(sourceId, sourceKey)
}

data class ChapterIdentity(
    val mangaId: MangaId,
    val branchId: String?,
    val sourceKey: String,
) {
    init {
        require(sourceKey.isNotBlank())
    }
}

data class Chapter(
    val id: ChapterId,
    val mangaId: MangaId,
    val sourceKey: String,
    val branchId: String?,
    val label: String,
    val volumeLabel: String? = null,
    val numberLabel: String? = null,
    val sourceOrder: Long? = null,
    val publishedAtMillis: Long? = null,
) {
    init {
        require(sourceOrder == null || sourceOrder >= 0)
        require(publishedAtMillis == null || publishedAtMillis >= 0)
    }

    val identity: ChapterIdentity get() = ChapterIdentity(mangaId, branchId, sourceKey)
}

sealed interface PageLocation {
    data class LocalUri(val value: String) : PageLocation

    /** A fetch locator can expire; it is not the page's stable identity. */
    data class RemoteUrl(val value: String) : PageLocation
}

data class Page(
    val id: PageId,
    val chapterId: ChapterId,
    val stableKey: String?,
    val index: Int,
    val sortPath: String,
    val location: PageLocation,
    val pixelWidth: Int? = null,
    val pixelHeight: Int? = null,
) {
    init {
        require(index >= 0)
        require(pixelWidth == null || pixelWidth > 0)
        require(pixelHeight == null || pixelHeight > 0)
    }
}

data class ReadingPosition(
    val mangaId: MangaId,
    val branchId: String?,
    val chapterId: ChapterId,
    val pageKey: String?,
    val pageIndexFallback: Int,
    val normalizedOffset: Float,
    val revision: String?,
    val updatedAtMillis: Long,
) {
    init {
        require(pageIndexFallback >= 0)
        require(normalizedOffset in 0f..1f)
        require(updatedAtMillis >= 0)
    }
}

/**
 * A provider lists ordered page descriptions separately from opening one page's bytes.
 * The caller owns and must close the returned stream.
 */
interface PageContentSource {
    suspend fun listPages(chapter: Chapter): List<Page>
    suspend fun openPage(page: Page): InputStream
}

object NaturalPageOrder : Comparator<String> {
    override fun compare(left: String, right: String): Int {
        val leftSegments = left.replace('\\', '/').split('/')
        val rightSegments = right.replace('\\', '/').split('/')
        val sharedCount = minOf(leftSegments.size, rightSegments.size)
        for (index in 0 until sharedCount) {
            val comparison = compareSegment(leftSegments[index], rightSegments[index])
            if (comparison != 0) return comparison
        }
        return leftSegments.size.compareTo(rightSegments.size)
    }

    private fun compareSegment(left: String, right: String): Int {
        var leftIndex = 0
        var rightIndex = 0
        while (leftIndex < left.length && rightIndex < right.length) {
            val leftChar = left[leftIndex]
            val rightChar = right[rightIndex]
            if (leftChar in '0'..'9' && rightChar in '0'..'9') {
                val leftEnd = digitEnd(left, leftIndex)
                val rightEnd = digitEnd(right, rightIndex)
                val leftRun = left.substring(leftIndex, leftEnd)
                val rightRun = right.substring(rightIndex, rightEnd)
                val numericComparison = compareNumericRuns(leftRun, rightRun)
                if (numericComparison != 0) return numericComparison
                // Equal numeric values remain distinct paths; lexical tie-breaking puts "02" before "2".
                val rawComparison = leftRun.compareTo(rightRun)
                if (rawComparison != 0) return rawComparison
                leftIndex = leftEnd
                rightIndex = rightEnd
            } else {
                val foldedComparison = leftChar.lowercaseChar().compareTo(rightChar.lowercaseChar())
                if (foldedComparison != 0) return foldedComparison
                val exactComparison = leftChar.compareTo(rightChar)
                if (exactComparison != 0) return exactComparison
                leftIndex++
                rightIndex++
            }
        }
        return (left.length - leftIndex).compareTo(right.length - rightIndex)
    }

    private fun digitEnd(value: String, from: Int): Int {
        var index = from
        while (index < value.length && value[index].isDigit()) index++
        return index
    }

    private fun compareNumericRuns(left: String, right: String): Int {
        val normalizedLeft = left.trimStart('0').ifEmpty { "0" }
        val normalizedRight = right.trimStart('0').ifEmpty { "0" }
        val lengthComparison = normalizedLeft.length.compareTo(normalizedRight.length)
        return if (lengthComparison != 0) {
            lengthComparison
        } else {
            normalizedLeft.compareTo(normalizedRight)
        }
    }
}

class PageSequence private constructor(val pages: List<Page>) {
    val size: Int get() = pages.size

    fun pageAt(index: Int): Page? = pages.getOrNull(index)

    fun labelAt(index: Int): String =
        if (pages.isEmpty()) "0 / 0" else "${index.coerceIn(pages.indices) + 1} / ${pages.size}"

    fun nextIndex(index: Int): Int? = when {
        pages.isEmpty() -> null
        index < 0 -> 0
        index >= pages.lastIndex -> null
        else -> index + 1
    }

    companion object {
        fun ordered(pages: Iterable<Page>): PageSequence {
            val sorted = pages.sortedWith { left, right ->
                NaturalPageOrder.compare(left.sortPath, right.sortPath)
                    .takeIf { it != 0 }
                    ?: left.index.compareTo(right.index).takeIf { it != 0 }
                    ?: left.id.value.compareTo(right.id.value)
            }
            return PageSequence(sorted.mapIndexed { index, page -> page.copy(index = index) })
        }
    }
}
