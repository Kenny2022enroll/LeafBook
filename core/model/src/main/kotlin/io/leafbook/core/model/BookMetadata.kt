package io.leafbook.core.model

/**
 * Everything a parser can learn about a book without laying out its text.
 *
 * This is the parser's output; [Book] is the persisted domain object the repositories hand out.
 * They are separate so that parsers never need to know about identifiers or storage paths.
 */
data class BookMetadata(
    val title: String,
    val author: String = "",
    val language: String? = null,
    val publisher: String? = null,
    val description: String? = null,
    val publishDate: String? = null,
    val isbn: String? = null,
    val subjects: List<String> = emptyList(),
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val cover: ByteArray? = null,
    val format: BookFormat,
    val chapterCount: Int = 0,
    /** Uncompressed byte size of every chapter, used to estimate progress before a chapter is read. */
    val chapterSizes: List<Long> = emptyList(),
) {
    override fun equals(other: Any?): Boolean = this === other || (
        other is BookMetadata &&
            title == other.title &&
            author == other.author &&
            language == other.language &&
            publisher == other.publisher &&
            description == other.description &&
            publishDate == other.publishDate &&
            isbn == other.isbn &&
            subjects == other.subjects &&
            seriesName == other.seriesName &&
            seriesIndex == other.seriesIndex &&
            format == other.format &&
            chapterCount == other.chapterCount &&
            chapterSizes == other.chapterSizes &&
            cover.contentEquals(other.cover)
        )

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + author.hashCode()
        result = 31 * result + (language?.hashCode() ?: 0)
        result = 31 * result + (seriesName?.hashCode() ?: 0)
        result = 31 * result + format.hashCode()
        result = 31 * result + chapterCount
        result = 31 * result + cover.contentHashCode()
        return result
    }
}
