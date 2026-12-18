package io.leafbook.feature.reader

/**
 * How the reader got to where they are.
 *
 * Turning the page, stepping into the next chapter and jumping to a place are three different
 * moves. They land on different pages, and they have to arrive differently: a page is turned,
 * a chapter is stepped into, and a jump is simply somewhere else. One number cannot say all of
 * that, so the reader says which kind of move it is.
 */
enum class ReaderMove {
    /** Turning the page inside a chapter. */
    PAGE,

    /** Stepping into the next chapter, or back into the previous one. */
    CHAPTER,

    /** Jumping to a place: the table of contents, a search result, a link. */
    JUMP,
}
