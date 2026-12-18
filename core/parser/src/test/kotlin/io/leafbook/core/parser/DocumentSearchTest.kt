package io.leafbook.core.parser

import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.SearchResult
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocumentSearchTest {
    private fun text(value: String) = ContentBlock.TextBlock(value)

    private val document: BookDocument = InMemoryDocument(
        metadata = BookMetadata(title = "书", format = BookFormat.TXT, chapterCount = 3),
        chapters = listOf(
            Chapter(0, "一", listOf(text("The cat sat on the mat."), ContentBlock.DividerBlock, text("concatenation"), text("scattered"))),
            Chapter(1, "二", listOf(ContentBlock.ImageBlock("a.png"))),
            Chapter(2, "三", listOf(text("再見，再見。"))),
        ),
        toc = emptyList(),
    )

    private suspend fun search(query: String, caseSensitive: Boolean = false, maxResults: Int = 500, onProgress: (Float) -> Unit = {}) =
        DocumentSearch(document).search(query, caseSensitive, maxResults, onProgress)

    @Test
    fun hitsCarryChapterOffsetsAndAnExcerpt() = runBlocking {
        // "cat" is also inside "concatenation" and "scattered": plain text search knows no word bounds.
        assertEquals(
            listOf(
                SearchResult(0, 4, 7, "The cat sat on the mat. concate"),
                SearchResult(0, 27, 30, "cat sat on the mat. concatenation scattered"),
                SearchResult(0, 39, 42, "the mat. concatenation scattered"),
            ),
            search("cat"),
        )
        // The offsets count into the chapter's text stream, separators included.
        val hit = search("scattered").single()
        assertEquals(SearchResult(0, 38, 47, "the mat. concatenation scattered"), hit)
        val chapter = document.loadChapter(0)
        assertEquals("scattered", chapter.textIndex.substring(hit.startChar, hit.endChar))
        assertEquals("cat", chapter.textIndex.substring(4, 7))
    }

    @Test
    fun matchesAreCaseInsensitiveByDefaultAndOverlapFree() = runBlocking {
        assertEquals(listOf(5 to 7, 9 to 11, 20 to 22, 28 to 30, 32 to 34, 40 to 42), search("at").map { it.startChar to it.endChar })
        assertEquals(listOf(2 to 0, 2 to 3), search("再見").map { it.chapterIndex to it.startChar })
        assertTrue(search("Cat", caseSensitive = true).isEmpty())
        assertEquals(3, search("Cat").size)
        assertEquals(listOf(4 to 7), search("cat", maxResults = 1).map { it.startChar to it.endChar })
    }

    @Test
    fun blankQueriesSearchNothing() = runBlocking {
        assertTrue(search("").isEmpty())
        assertTrue(search("   ").isEmpty())
    }

    @Test
    fun progressCoversEveryChapter() = runBlocking {
        val progress = ArrayList<Float>()
        search("再見", onProgress = progress::add)
        assertEquals(listOf(1f / 3, 2f / 3, 1f), progress)
    }

    @Test
    fun aChapterThatCannotBeReadDoesNotHideTheRest() = runBlocking {
        val damaged = object : BookDocument by document {
            override suspend fun loadChapter(index: Int): Chapter =
                if (index == 0) throw ParseException("broken chapter") else document.loadChapter(index)
        }
        val progress = ArrayList<Float>()
        val results = DocumentSearch(damaged).search("再見", onProgress = progress::add)
        assertEquals(2, results.size)
        assertEquals(listOf(2f / 3, 1f), progress)
    }
}
