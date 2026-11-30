package com.ooustream.iptv.common

/**
 * How much of a long list a poster grid shows, growing as the viewer nears the end.
 *
 * Before this the Movies and Series grids stopped at a fixed 3,000 titles ("Showing the first
 * 3,000 of N… use search"), added on 2026-11-05 when a 125,000-title category built every card
 * at once and filled the heap. A customer asked to browse a whole category (2026-11-30). The
 * list itself is already in memory; only the cards are built a page at a time now.
 *
 * Pure Kotlin (JUnit: GridPagerTest). The fragment owns the adapter; this only does the counting.
 */
class GridPager(
    private val page: Int = PAGE,
    private val lookAhead: Int = LOOK_AHEAD,
) {
    private var source: Any? = null
    private var filter: String = ""

    /** How many items of the current list the grid may show. */
    var limit: Int = page
        private set

    /**
     * Call before building the grid's items. A different list (another category) or another
     * search text starts again at one page; the same list keeps what was already loaded, so a
     * rebuild for watch progress or coming back from a title doesn't lose the viewer's place.
     */
    fun sync(source: Any?, filter: String) {
        if (source !== this.source || filter != this.filter) {
            this.source = source
            this.filter = filter
            limit = page
        }
    }

    /** True when [position] is within [lookAhead] of the last shown item and more exist. */
    fun shouldGrow(position: Int, shown: Int, total: Int): Boolean =
        shown in 1 until total && position >= shown - lookAhead

    /**
     * Raises [limit] by one page (never past [total]) and returns the index range to append,
     * or null when [shown] already covers the list.
     */
    fun grow(shown: Int, total: Int): IntRange? {
        if (shown >= total) return null
        limit = minOf(shown + page, total)
        return shown until limit
    }

    companion object {
        const val PAGE = 3_000
        /** 15 rows of 4 on a TV: the next page is in place before the cursor reaches the end. */
        const val LOOK_AHEAD = 60
    }
}
