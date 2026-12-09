package com.ooustream.iptv.parental

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks, per section, whether parental blocks still need re-matching onto a new provider's
 * category ids.
 *
 * Blocks are stored as `(section, categoryId)`. When the app is pointed at a different panel
 * those ids are meaningless: a block either matches nothing (adult content becomes visible) or,
 * worse, matches a category the user never blocked. The entity also carries `categoryName`,
 * which is stable across panels, so the fix is to re-match by name — see
 * `ContentFilterManager.filterCategories`, which gets the live catalogue handed to it anyway.
 *
 * Armed by `ProviderMigration`; cleared per section as each one is re-matched. While a section is
 * armed, `ContentFilterManager` additionally blocks adult categories by NAME, so a child is never
 * exposed during the gap between the switch and the first category load.
 *
 * Persisted rather than held in memory: the re-match needs the live catalogue, and an install
 * that is killed (or never regains network) before that arrives must stay protected across
 * restarts.
 */
@Singleton
class ParentalRemapState @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Arms the by-NAME re-match for a real provider move. It also switches the keep-ids mode off:
     * after a move the stored ids are another panel's, and keeping the ones that happen to exist
     * would block categories nobody chose.
     */
    fun armAllSections() {
        prefs.edit().apply {
            SECTIONS.forEach {
                putBoolean(key(it), true)
                putBoolean(keepIdsKey(it), false)
            }
        }.apply()
    }

    /**
     * Arms a re-match that also keeps every row whose id still exists (see
     * [BlockRules.rebuild]). For installs where the stored ids may be either panel's.
     */
    fun armRepair() {
        prefs.edit().apply {
            SECTIONS.forEach {
                putBoolean(key(it), true)
                putBoolean(keepIdsKey(it), true)
            }
        }.apply()
    }

    fun keepsIds(section: String): Boolean = prefs.getBoolean(keepIdsKey(section), false)

    fun isPending(section: String): Boolean = prefs.getBoolean(key(section), false)

    fun clear(section: String) {
        prefs.edit().putBoolean(key(section), false).putBoolean(keepIdsKey(section), false).apply()
    }

    private fun key(section: String) = "remap_pending_$section"
    private fun keepIdsKey(section: String) = "remap_keep_ids_$section"

    companion object {
        val SECTIONS = listOf("live", "vod", "series")
        private const val PREFS = "ooustream_parental_remap"
    }
}
