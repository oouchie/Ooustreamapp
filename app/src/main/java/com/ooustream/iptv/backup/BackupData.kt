package com.ooustream.iptv.backup

import com.ooustream.iptv.data.local.entity.FavoriteEntity
import com.ooustream.iptv.data.local.entity.WatchProgressEntity

data class BackupData(
    val version: Int = CURRENT_VERSION,
    val timestamp: Long = System.currentTimeMillis(),
    val favorites: List<FavoriteEntity> = emptyList(),
    val watchProgress: List<WatchProgressEntity> = emptyList()
) {
    companion object {
        const val CURRENT_VERSION = 2

        /**
         * A restore replaces what is on the device, so a backup with nothing in it must not be
         * applied. The casts are deliberate: Gson can leave a non-null Kotlin field null when the
         * JSON says `"favorites": null`.
         */
        fun hasContent(data: BackupData): Boolean {
            @Suppress("USELESS_CAST")
            val favorites = (data.favorites as List<FavoriteEntity>?)?.size ?: 0
            @Suppress("USELESS_CAST")
            val progress = (data.watchProgress as List<WatchProgressEntity>?)?.size ?: 0
            return favorites + progress > 0
        }
    }
}
