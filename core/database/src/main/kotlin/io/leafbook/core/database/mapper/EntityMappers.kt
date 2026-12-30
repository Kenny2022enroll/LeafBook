package io.leafbook.core.database.mapper

import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.entity.BookmarkEntity
import io.leafbook.core.database.entity.FontEntity
import io.leafbook.core.database.entity.GroupEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.ProgressEntity
import io.leafbook.core.database.entity.ReadingLogEntity
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookGroup
import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.FontInfo
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.HighlightStyle
import io.leafbook.core.model.ReadingLog
import io.leafbook.core.model.ReadingProgress
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

private val json = Json { ignoreUnknownKeys = true }
private val stringList = ListSerializer(String.serializer())

private fun encodeStrings(values: List<String>): String = json.encodeToString(stringList, values)

private fun decodeStrings(encoded: String): List<String> =
    if (encoded.isBlank()) emptyList() else runCatching { json.decodeFromString(stringList, encoded) }.getOrDefault(emptyList())

private inline fun <reified E : Enum<E>> parse(name: String, fallback: E): E =
    runCatching { enumValueOf<E>(name) }.getOrDefault(fallback)

fun BookEntity.toDomain(): Book = Book(
    id = id,
    filePath = filePath,
    title = title,
    author = author,
    format = parse(format, BookFormat.TXT),
    sizeBytes = sizeBytes,
    hash = hash,
    coverPath = coverPath,
    language = language,
    publisher = publisher,
    description = description,
    publishDate = publishDate,
    isbn = isbn,
    subjects = decodeStrings(subjectsJson),
    seriesName = seriesName,
    seriesIndex = seriesIndex,
    chapterCount = chapterCount,
    totalChars = totalChars,
    addedAt = addedAt,
    lastReadAt = lastReadAt,
    isArchived = isArchived,
    archivedAt = archivedAt,
)

fun Book.toEntity(): BookEntity = BookEntity(
    id = id,
    filePath = filePath,
    title = title,
    author = author,
    format = format.name,
    sizeBytes = sizeBytes,
    hash = hash,
    coverPath = coverPath,
    language = language,
    publisher = publisher,
    description = description,
    publishDate = publishDate,
    isbn = isbn,
    subjectsJson = encodeStrings(subjects),
    seriesName = seriesName,
    seriesIndex = seriesIndex,
    chapterCount = chapterCount,
    totalChars = totalChars,
    addedAt = addedAt,
    lastReadAt = lastReadAt,
    isArchived = isArchived,
    archivedAt = archivedAt,
)

fun ProgressEntity.toDomain(): ReadingProgress = ReadingProgress(
    bookId = bookId,
    chapterIndex = chapterIndex,
    charOffset = charOffset,
    percent = percent,
    updatedAt = updatedAt,
    isFinished = isFinished,
)

fun ReadingProgress.toEntity(): ProgressEntity = ProgressEntity(
    bookId = bookId,
    chapterIndex = chapterIndex,
    charOffset = charOffset,
    percent = percent,
    updatedAt = updatedAt,
    isFinished = isFinished,
)

fun HighlightEntity.toDomain(): Highlight = Highlight(
    id = id,
    bookId = bookId,
    chapterIndex = chapterIndex,
    startChar = startChar,
    endChar = endChar,
    text = text,
    note = note,
    color = parse(color, HighlightColor.YELLOW),
    style = parse(style, HighlightStyle.BACKGROUND),
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun Highlight.toEntity(): HighlightEntity = HighlightEntity(
    id = id,
    bookId = bookId,
    chapterIndex = chapterIndex,
    startChar = startChar,
    endChar = endChar,
    text = text,
    note = note,
    color = color.name,
    style = style.name,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun BookmarkEntity.toDomain(): Bookmark = Bookmark(
    id = id,
    bookId = bookId,
    chapterIndex = chapterIndex,
    charOffset = charOffset,
    chapterTitle = chapterTitle,
    excerpt = excerpt,
    createdAt = createdAt,
)

fun Bookmark.toEntity(): BookmarkEntity = BookmarkEntity(
    id = id,
    bookId = bookId,
    chapterIndex = chapterIndex,
    charOffset = charOffset,
    chapterTitle = chapterTitle,
    excerpt = excerpt,
    createdAt = createdAt,
)

fun GroupEntity.toDomain(): BookGroup = BookGroup(id = id, name = name, sortOrder = sortOrder, createdAt = createdAt)

fun BookGroup.toEntity(): GroupEntity = GroupEntity(id = id, name = name, sortOrder = sortOrder, createdAt = createdAt)

fun FontEntity.toDomain(): FontInfo = FontInfo(
    id = id,
    displayName = displayName,
    familyName = familyName,
    filePath = filePath,
    weight = weight,
    isItalic = isItalic,
    isBuiltIn = isBuiltIn,
)

fun FontInfo.toEntity(): FontEntity = FontEntity(
    id = id,
    displayName = displayName,
    familyName = familyName,
    filePath = filePath,
    weight = weight,
    isItalic = isItalic,
    isBuiltIn = isBuiltIn,
)

fun ReadingLogEntity.toDomain(): ReadingLog = ReadingLog(
    bookId = bookId,
    dayEpoch = dayEpoch,
    durationMillis = durationMillis,
    charsRead = charsRead,
)
