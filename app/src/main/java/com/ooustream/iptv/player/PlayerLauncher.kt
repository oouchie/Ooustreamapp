package com.ooustream.iptv.player

import android.content.Context
import android.util.Log
import androidx.fragment.app.Fragment
import com.ooustream.iptv.data.model.ContentType
import com.ooustream.iptv.player.vlc.VlcPlaybackFragment

/**
 * The one way the app opens the fullscreen player. Same arguments as
 * [OoustreamPlaybackFragment.newInstance]; returns the VLC player or the Classic one per
 * [PlayerEnginePrefs.resolve] (decided from values already on the device, never the network).
 *
 * Not routed through here, on purpose: the Classic player's own internal restarts (it stays
 * Classic), the `playtest` deep link (it names its engine), the VLC player's "Play with Classic
 * player" button.
 */
object PlayerLauncher {

    @Volatile private var appContext: Context? = null

    /** Called from [com.ooustream.iptv.OoustreamApp.onCreate]. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isPlayer(fragment: Fragment?): Boolean =
        fragment is OoustreamPlaybackFragment || fragment is VlcPlaybackFragment

    fun newInstance(
        streamUrl: String,
        contentType: ContentType,
        streamId: String,
        streamName: String,
        streamIcon: String = "",
        seriesId: Int = 0,
        seasonNum: Int = 0,
        episodeNum: Int = 0,
        forceStartFromBeginning: Boolean = false,
        seriesName: String = "",
        catchUp: Boolean = false,
        startPositionMs: Long = -1L,
        freshRestarts: Int = 0,
        allowFreshRestart: Boolean = true,
    ): Fragment {
        val ctx = appContext
        val decision = if (ctx != null) PlayerEnginePrefs.resolve(ctx)
        else PlayerEnginePrefs.Decision(PlayerEngine.CLASSIC, "no_context")
        Log.w("OOUSTREAM_VLC", "ENGINE_PICK engine=${decision.engine} reason=${decision.reason} type=$contentType")
        return if (decision.engine == PlayerEngine.VLC) {
            VlcPlaybackFragment.newInstance(
                streamUrl = streamUrl, contentType = contentType, streamId = streamId,
                streamName = streamName, streamIcon = streamIcon, seriesId = seriesId,
                seasonNum = seasonNum, episodeNum = episodeNum,
                forceStartFromBeginning = forceStartFromBeginning, seriesName = seriesName,
                catchUp = catchUp, startPositionMs = startPositionMs,
            )
        } else {
            OoustreamPlaybackFragment.newInstance(
                streamUrl = streamUrl, contentType = contentType, streamId = streamId,
                streamName = streamName, streamIcon = streamIcon, seriesId = seriesId,
                seasonNum = seasonNum, episodeNum = episodeNum,
                forceStartFromBeginning = forceStartFromBeginning, seriesName = seriesName,
                catchUp = catchUp, startPositionMs = startPositionMs,
                freshRestarts = freshRestarts, allowFreshRestart = allowFreshRestart,
            )
        }
    }
}
