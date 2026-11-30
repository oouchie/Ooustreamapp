package com.ooustream.iptv.deeplink

import android.net.Uri

sealed class DeepLinkTarget {
    data class Live(val streamId: String) : DeepLinkTarget()
    data class Vod(val streamId: String) : DeepLinkTarget()
    data class Series(val seriesId: String) : DeepLinkTarget()
    data class Search(val query: String) : DeepLinkTarget()
    object Home : DeepLinkTarget()
    object LiveTv : DeepLinkTarget()
    object Favorites : DeepLinkTarget()
    object Movies : DeepLinkTarget()
    /** Trial only: the Leanback Home, to compare against the Hub. */
    object OldHome : DeepLinkTarget()
    object OldLive : DeepLinkTarget()
    object Guide : DeepLinkTarget()
    object CatchUp : DeepLinkTarget()
    /**
     * Engine comparison (VLC-engine work, 2026-11): plays one stream straight in a chosen player.
     *   ooustream://playtest/live/{channelId}?engine=vlc|classic
     *   ooustream://playtest/vod/{movieId}?engine=vlc|classic
     *   ooustream://playtest/series/{episodeId}?engine=vlc|classic&ext=mkv
     * By name (the app resolves the id and file type from the catalogue, id = 0):
     *   ooustream://playtest/find/vod?q=back+to+the+future&engine=vlc   (&p=4k for the "4K: " copy)
     *   ooustream://playtest/find/series?q=ted+lasso&s=3&e=4&engine=classic
     * `t=7090` starts a VOD/series title at that second (both players).
     * `v=1` turns on libVLC's verbose logcat output. Needs a signed-in app, like every deep link.
     */
    data class PlayTest(
        val kind: String,
        val id: Int,
        val vlc: Boolean,
        val ext: String?,
        val verbose: Boolean,
        val query: String? = null,
        val season: Int = 0,
        val episode: Int = 0,
        /** `p=4k`: only catalogue names that start with this tag ("4K: Black and Blue (2019)"). */
        val namePrefix: String? = null,
        /** `t=<seconds>`: start a VOD/series title there (both players), -1 = from the beginning. */
        val startMs: Long = -1L,
    ) : DeepLinkTarget()
}

object DeepLinkRouter {

    /**
     * Parse a deep link URI into a navigation target.
     *
     * Supported schemes:
     *   ooustream://live/{streamId}
     *   ooustream://vod/{streamId}
     *   ooustream://series/{seriesId}
     *   ooustream://search?q={query}
     *   ooustream://home
     *   ooustream://livetv
     *   ooustream://favorites
     */
    fun parse(uri: Uri?): DeepLinkTarget? {
        uri ?: return null

        val scheme = uri.scheme?.lowercase()
        if (scheme != "ooustream") return null

        val host = uri.host?.lowercase() ?: return null
        val pathSegments = uri.pathSegments

        return when (host) {
            "live" -> {
                val streamId = pathSegments.firstOrNull() ?: return null
                val id = streamId.toIntOrNull() ?: return null
                if (id <= 0) return null
                DeepLinkTarget.Live(streamId)
            }
            "vod" -> {
                val streamId = pathSegments.firstOrNull() ?: return null
                val id = streamId.toIntOrNull() ?: return null
                if (id <= 0) return null
                DeepLinkTarget.Vod(streamId)
            }
            "series" -> {
                val seriesId = pathSegments.firstOrNull() ?: return null
                val id = seriesId.toIntOrNull() ?: return null
                if (id <= 0) return null
                DeepLinkTarget.Series(seriesId)
            }
            "search" -> {
                val query = uri.getQueryParameter("q")?.take(200) ?: return null
                if (query.isBlank()) return null
                DeepLinkTarget.Search(query)
            }
            "home" -> DeepLinkTarget.Home
            "livetv" -> DeepLinkTarget.LiveTv
            "favorites" -> DeepLinkTarget.Favorites
            "movies" -> DeepLinkTarget.Movies
            "oldhome" -> DeepLinkTarget.OldHome
            "oldlive" -> DeepLinkTarget.OldLive
            "guide" -> DeepLinkTarget.Guide
            "catchup" -> DeepLinkTarget.CatchUp
            "playtest" -> {
                val find = pathSegments.getOrNull(0)?.lowercase() == "find"
                val kind = pathSegments.getOrNull(if (find) 1 else 0)?.lowercase() ?: return null
                if (kind != "live" && kind != "vod" && kind != "series") return null
                val query = if (find) uri.getQueryParameter("q")?.trim()?.take(120) else null
                if (find && (query.isNullOrBlank() || kind == "live")) return null
                val id = if (find) 0 else
                    pathSegments.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
                DeepLinkTarget.PlayTest(
                    kind = kind,
                    id = id,
                    vlc = uri.getQueryParameter("engine")?.lowercase() != "classic",
                    ext = uri.getQueryParameter("ext")?.lowercase()?.takeIf { it.matches(Regex("[a-z0-9]{2,5}")) },
                    verbose = uri.getQueryParameter("v") == "1",
                    query = query,
                    season = uri.getQueryParameter("s")?.toIntOrNull() ?: 0,
                    episode = uri.getQueryParameter("e")?.toIntOrNull() ?: 0,
                    namePrefix = uri.getQueryParameter("p")?.trim()?.take(8)?.takeIf { it.isNotEmpty() },
                    startMs = uri.getQueryParameter("t")?.toLongOrNull()?.takeIf { it > 0 }?.times(1000) ?: -1L,
                )
            }
            else -> null
        }
    }
}
