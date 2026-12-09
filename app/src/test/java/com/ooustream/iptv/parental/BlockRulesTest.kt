package com.ooustream.iptv.parental

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockRulesTest {

    private val blocked = setOf("live_12", "vod_7")
    private val blockedNames = setOf("live|sports uk", "series|horror")
    private val adult: (String) -> Boolean = { it.contains("18+") || it.contains("adult", ignoreCase = true) }

    // ── saved rows (favorites, recommendations) ──

    @Test fun `saved row in a blocked category is hidden`() {
        assertFalse(BlockRules.keepSaved(true, blocked, "live", "12"))
    }

    @Test fun `saved row in an allowed category is shown`() {
        assertTrue(BlockRules.keepSaved(true, blocked, "live", "13"))
    }

    @Test fun `saved row with an unknown category is hidden while filtering is on`() {
        assertFalse(BlockRules.keepSaved(true, blocked, "vod", null))
    }

    @Test fun `nothing is hidden while filtering is off`() {
        assertTrue(BlockRules.keepSaved(false, blocked, "live", "12"))
        assertTrue(BlockRules.keepSaved(false, blocked, "vod", null))
        assertTrue(BlockRules.keepByName(false, blockedNames, "live", "Sports UK"))
    }

    @Test fun `the same id in another section is not blocked`() {
        assertTrue(BlockRules.keepSaved(true, blocked, "series", "12"))
    }

    // ── rows that only carry a category name ──

    @Test fun `name match ignores case and outer spaces`() {
        assertFalse(BlockRules.keepByName(true, blockedNames, "live", "  SPORTS uk "))
        assertTrue(BlockRules.keepByName(true, blockedNames, "live", "Sports US"))
    }

    @Test fun `a missing or blank name is hidden while filtering is on`() {
        assertFalse(BlockRules.keepByName(true, blockedNames, "live", null))
        assertFalse(BlockRules.keepByName(true, blockedNames, "live", "  "))
    }

    // ── rebuilding blocks against the current category list ──

    private val catalogue = listOf(
        BlockRules.Cat("101", "Kids"),
        BlockRules.Cat("102", "Horror"),
        BlockRules.Cat("103", "18+ | Late Night"),
        BlockRules.Cat("104", "Adults Only"),
        BlockRules.Cat("7", "News")
    )

    @Test fun `a block follows its name to the new id`() {
        val rows = listOf(BlockRules.Row("55", "Horror", 9L))
        val out = BlockRules.rebuild(rows, catalogue, keepIdMatches = false, isAdultName = adult)
        assertEquals(listOf(BlockRules.Row("102", "Horror", 9L)), out)
    }

    @Test fun `provider move drops a row whose name is gone, even if its old id exists`() {
        val rows = listOf(BlockRules.Row("7", "Horror Classics", 9L))
        val out = BlockRules.rebuild(rows, catalogue, keepIdMatches = false, isAdultName = adult)
        assertTrue(out.isEmpty())
    }

    @Test fun `repair never unblocks an id that is blocked today`() {
        // Stored against the current panel, then the provider renamed the category.
        val rows = listOf(BlockRules.Row("7", "World News", 9L))
        val out = BlockRules.rebuild(rows, catalogue, keepIdMatches = true, isAdultName = adult)
        assertEquals(listOf(BlockRules.Row("7", "News", 9L)), out)
    }

    @Test fun `repair restores a block whose id moved, and keeps the id that still exists`() {
        // Stored against the OLD panel: "Horror" was id 7 there; on this panel 7 is News.
        val rows = listOf(BlockRules.Row("7", "Horror", 9L))
        val out = BlockRules.rebuild(rows, catalogue, keepIdMatches = true, isAdultName = adult)
        assertEquals(setOf("102", "7"), out.map { it.categoryId }.toSet())
    }

    @Test fun `repair of an unchanged block is the same block`() {
        val rows = listOf(BlockRules.Row("101", "Kids", 9L))
        val out = BlockRules.rebuild(rows, catalogue, keepIdMatches = true, isAdultName = adult)
        assertEquals(rows, out)
    }

    @Test fun `a row with neither name nor id in the list is dropped`() {
        val rows = listOf(BlockRules.Row("999", "Gone", 9L))
        assertTrue(BlockRules.rebuild(rows, catalogue, keepIdMatches = true, isAdultName = adult).isEmpty())
    }

    @Test fun `a row saved with no name is kept by id in a repair`() {
        val rows = listOf(BlockRules.Row("101", "", 9L))
        val out = BlockRules.rebuild(rows, catalogue, keepIdMatches = true, isAdultName = adult)
        assertEquals(listOf("101"), out.map { it.categoryId })
    }

    @Test fun `an adult block re-blocks every adult category on this panel`() {
        val rows = listOf(BlockRules.Row("900", "XXX Adult", 9L))
        val out = BlockRules.rebuild(rows, catalogue, keepIdMatches = true, isAdultName = adult, now = 1L)
        assertEquals(setOf("103", "104"), out.map { it.categoryId }.toSet())
    }

    @Test fun `no adult block means adult categories are left as they are`() {
        val rows = listOf(BlockRules.Row("101", "Kids", 9L))
        val out = BlockRules.rebuild(rows, catalogue, keepIdMatches = true, isAdultName = adult)
        assertEquals(listOf("101"), out.map { it.categoryId })
    }

    @Test fun `two categories with the same name are both blocked`() {
        val twins = listOf(BlockRules.Cat("201", "Horror"), BlockRules.Cat("202", "horror "), BlockRules.Cat("203", "Drama"))
        val rows = listOf(BlockRules.Row("7", "Horror", 9L))
        val out = BlockRules.rebuild(rows, twins, keepIdMatches = false, isAdultName = adult)
        assertEquals(setOf("201", "202"), out.map { it.categoryId }.toSet())
    }
}
