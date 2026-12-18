package io.leafbook.core.parser

import io.leafbook.core.common.coroutines.AppDispatchers
import io.leafbook.core.common.coroutines.DefaultAppDispatchers
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.SearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Full-text search across a book.
 *
 * Books are not indexed on disk: chapters are decoded in order and scanned, progress is reported
 * through [onProgress], and the scan stops at [maxResults]. That keeps storage down to the book
 * itself, which matters on phones with large libraries, and is fast enough because a chapter is
 * decompressed at most once.
 */
class DocumentSearch(
    private val document: BookDocument,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
) {
    suspend fun search(
        query: String,
        caseSensitive: Boolean = false,
        maxResults: Int = DEFAULT_MAX_RESULTS,
        onProgress: (Float) -> Unit = {},
    ): List<SearchResult> = withContext(dispatchers.default) {
        val needle = query.trim()
        val results = ArrayList<SearchResult>()
        if (needle.isEmpty()) return@withContext results

        for (chapterIndex in 0 until document.chapterCount) {
            coroutineContext.ensureActive()
            // A chapter that cannot be decoded must not hide the hits in the chapters after it.
            val index = try {
                document.loadChapter(chapterIndex).textIndex
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: continue
            onProgress((chapterIndex + 1f) / document.chapterCount)
            for ((blockIndex, block) in index.blocks.withIndex()) {
                val text = (block as? ContentBlock.TextBlock)?.text ?: continue
                var from = 0
                while (results.size < maxResults) {
                    val found = text.indexOf(needle, from, ignoreCase = !caseSensitive)
                    if (found < 0) break
                    val start = index.toGlobal(blockIndex, found)
                    val end = start + needle.length
                    results += SearchResult(
                        chapterIndex = chapterIndex,
                        startChar = start,
                        endChar = end,
                        excerpt = excerpt(index.substring((start - CONTEXT_CHARS).coerceAtLeast(0), (end + CONTEXT_CHARS).coerceAtMost(index.charCount))),
                    )
                    from = found + needle.length
                }
                if (results.size >= maxResults) return@withContext results
            }
        }
        results
    }

    /** The context window on a single line, shortened when it is too long to show in a list. */
    private fun excerpt(context: String): String {
        val text = context.replace(WHITESPACE, " ").trim()
        return if (text.length <= MAX_EXCERPT_LENGTH) text else text.take(MAX_EXCERPT_LENGTH) + "…"
    }

    private companion object {
        const val DEFAULT_MAX_RESULTS = 500
        const val CONTEXT_CHARS = 24
        const val MAX_EXCERPT_LENGTH = 120
        val WHITESPACE = Regex("\\s+")
    }
}
