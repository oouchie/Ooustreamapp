package com.ooustream.iptv.parental

/**
 * The parental-block decisions, with no Android in them, so every screen applies the same rule
 * and the rule has JVM tests (`BlockRulesTest`).
 *
 * Three kinds of list reach the app:
 *  - **catalogue rows** (a category's channels, the movie list): the category is always known;
 *  - **saved rows** (favorites, the offline search index, recommendations): the category can be
 *    missing, so an unknown one is hidden while filtering is on (fail closed);
 *  - rows that only carry a category **name** (the search index, "Live Now" scores).
 */
object BlockRules {

    fun key(section: String, categoryId: String) = "${section}_$categoryId"

    fun nameKey(section: String, categoryName: String) =
        "$section|${categoryName.trim().lowercase()}"

    /** A saved row is shown only when its category is known and not blocked. */
    fun keepSaved(active: Boolean, blockedKeys: Set<String>, section: String, categoryId: String?): Boolean {
        if (!active) return true
        return categoryId != null && key(section, categoryId) !in blockedKeys
    }

    /** Same rule for rows that carry a category name instead of an id. */
    fun keepByName(active: Boolean, blockedNames: Set<String>, section: String, categoryName: String?): Boolean {
        if (!active) return true
        return !categoryName.isNullOrBlank() && nameKey(section, categoryName) !in blockedNames
    }

    data class Row(val categoryId: String, val categoryName: String, val blockedAt: Long = 0L)
    data class Cat(val categoryId: String, val categoryName: String)

    /**
     * Rebuilds one section's blocked rows against the provider's current category list.
     *
     * A row follows its category NAME to that category's current id. With [keepIdMatches] a row
     * whose id still exists is kept as well: used for the one-time repair on installs where we
     * cannot tell whether the stored ids are the old panel's or the current one's, so nothing that
     * is blocked today may become unblocked. Without it (a real provider move) the old ids mean
     * nothing and only names are followed.
     *
     * When the user had blocked an adult-named category, every adult-named category in the
     * current list is blocked too: the same rule the provider-move re-match has always used.
     */
    fun rebuild(
        existing: List<Row>,
        categories: List<Cat>,
        keepIdMatches: Boolean,
        isAdultName: (String) -> Boolean,
        now: Long = System.currentTimeMillis()
    ): List<Row> {
        // Two categories can share a name. A block that follows its name blocks all of them:
        // picking one would leave the other visible.
        val byName = categories.groupBy { it.categoryName.trim().lowercase() }
        val byId = categories.associateBy { it.categoryId }

        val rebuilt = LinkedHashMap<String, Row>()
        existing.forEach { row ->
            val nameKey = row.categoryName.trim().lowercase()
            if (nameKey.isNotEmpty()) {
                byName[nameKey].orEmpty().forEach { match ->
                    rebuilt.putIfAbsent(
                        match.categoryId, Row(match.categoryId, match.categoryName, row.blockedAt)
                    )
                }
            }
            if (keepIdMatches) {
                val byIdMatch = byId[row.categoryId]
                if (byIdMatch != null) {
                    rebuilt.putIfAbsent(
                        byIdMatch.categoryId,
                        Row(byIdMatch.categoryId, byIdMatch.categoryName, row.blockedAt)
                    )
                }
            }
        }
        if (existing.any { isAdultName(it.categoryName) }) {
            categories.filter { isAdultName(it.categoryName) }.forEach { cat ->
                rebuilt.putIfAbsent(cat.categoryId, Row(cat.categoryId, cat.categoryName, now))
            }
        }
        return rebuilt.values.toList()
    }
}
