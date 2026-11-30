package com.ooustream.iptv.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridPagerTest {
    private val list = Any()

    @Test fun shortListNeverGrows() {
        val p = GridPager(page = 3_000, lookAhead = 60)
        p.sync(list, "")
        assertFalse(p.shouldGrow(position = 899, shown = 900, total = 900))
        assertNull(p.grow(shown = 900, total = 900))
    }

    /** The 2020s decade held 9,329 movies: three pages, then the fourth is the 329 left over. */
    @Test fun growsPageByPageToTheEnd() {
        val p = GridPager(page = 3_000, lookAhead = 60)
        p.sync(list, "")
        assertEquals(3_000, p.limit)
        assertFalse(p.shouldGrow(2_000, shown = 3_000, total = 9_329))
        assertTrue(p.shouldGrow(2_940, shown = 3_000, total = 9_329))
        assertEquals(3_000 until 6_000, p.grow(3_000, 9_329))
        assertEquals(6_000 until 9_000, p.grow(6_000, 9_329))
        assertEquals(9_000 until 9_329, p.grow(9_000, 9_329))
        assertEquals(9_329, p.limit)
        assertFalse(p.shouldGrow(9_328, shown = 9_329, total = 9_329))
        assertNull(p.grow(9_329, 9_329))
    }

    @Test fun sameListKeepsItsPlace() {
        val p = GridPager(page = 3_000, lookAhead = 60)
        p.sync(list, "")
        p.grow(3_000, 9_329)
        p.sync(list, "")           // watch-progress rebuild, or back from a title
        assertEquals(6_000, p.limit)
    }

    @Test fun anotherCategoryOrSearchStartsAgain() {
        val p = GridPager(page = 3_000, lookAhead = 60)
        p.sync(list, "")
        p.grow(3_000, 9_329)
        p.sync(Any(), "")
        assertEquals(3_000, p.limit)
        p.grow(3_000, 9_329)
        p.sync(list, "bat")
        assertEquals(3_000, p.limit)
    }

    @Test fun emptyGridDoesNotAskForMore() {
        val p = GridPager()
        p.sync(list, "")
        assertFalse(p.shouldGrow(position = -1, shown = 0, total = 0))
        assertFalse(p.shouldGrow(position = 0, shown = 0, total = 500))
    }
}
