package com.ooustream.iptv.player

import android.content.Context
import android.os.Build
import com.google.gson.annotations.SerializedName
import com.ooustream.iptv.BuildConfig
import com.ooustream.iptv.common.DeviceUtils
import com.ooustream.iptv.settings.NetworkSettings

/** Which fullscreen player a title opens in. */
enum class PlayerEngine { VLC, CLASSIC }

/**
 * The `player` block of `update.json`. Every field is optional: Gson builds this class without
 * running a constructor, so a missing field is null, never a Kotlin default.
 *
 * ```json
 * "player": { "default": "vlc", "classic_hardware": ["mt8695", "mt8167"],
 *             "force_classic": false, "force_until_version_code": 0 }
 * ```
 */
data class RemotePlayerConfig(
    /** "vlc" or "classic": what people get when they have not chosen in Settings. */
    @SerializedName("default") val default: String? = null,
    /** `Build.HARDWARE` substrings that default to Classic (they can still pick VLC). */
    @SerializedName("classic_hardware") val classicHardware: List<String>? = null,
    /** Kill switch: Classic for everyone, over a Settings choice too. */
    @SerializedName("force_classic") val forceClassic: Boolean? = null,
    /** The kill switch stops applying from this version code on (0 = applies to every version). */
    @SerializedName("force_until_version_code") val forceUntilVersionCode: Int? = null,
)

/**
 * Picks the engine from values already on the device. It never waits on the network: the remote
 * block is whatever the last launch fetched (see [com.ooustream.iptv.OoustreamApp]).
 *
 * Order: phone / self-signed setting → remote kill switch → local crash guard → Settings choice →
 * remote default + `classic_hardware` → built-in default (VLC, mt8695/mt8167 on Classic).
 */
object PlayerEnginePrefs {

    data class Inputs(
        val isTv: Boolean,
        val selfSignedCerts: Boolean,
        val hardware: String,
        val versionCode: Int,
        val remote: RemotePlayerConfig?,
        /** Version code the local guard tripped on, 0 = never. */
        val guardVersionCode: Int,
        val userChoice: PlayerEngine?,
    )

    data class Decision(val engine: PlayerEngine, val reason: String)

    /** Used when no `player` block has ever been fetched. */
    val BUILT_IN_CLASSIC_HARDWARE = listOf("mt8695", "mt8167")

    /** Pure: the whole decision, for the JVM test. */
    fun decide(i: Inputs): Decision {
        // Phones are served by the Flutter app; on the odd phone install keep the player whose
        // touch gestures exist.
        if (!i.isTv) return Decision(PlayerEngine.CLASSIC, "phone")
        // libVLC does its own TLS and ignores this setting: a provider with a self-signed
        // certificate would fail on every title.
        if (i.selfSignedCerts) return Decision(PlayerEngine.CLASSIC, "self_signed_certs")
        val r = i.remote
        if (r?.forceClassic == true) {
            val until = r.forceUntilVersionCode ?: 0
            if (until <= 0 || i.versionCode < until) return Decision(PlayerEngine.CLASSIC, "remote_force")
        }
        if (i.guardVersionCode == i.versionCode) return Decision(PlayerEngine.CLASSIC, "crash_guard")
        i.userChoice?.let { return Decision(it, "user") }
        val hw = i.hardware.lowercase()
        val classicHw = r?.classicHardware ?: BUILT_IN_CLASSIC_HARDWARE
        if (classicHw.any { it.isNotBlank() && hw.contains(it.lowercase()) }) {
            return Decision(PlayerEngine.CLASSIC, "classic_hardware")
        }
        if (r?.default?.equals("classic", ignoreCase = true) == true) {
            return Decision(PlayerEngine.CLASSIC, "remote_default")
        }
        return Decision(PlayerEngine.VLC, if (r?.default != null) "remote_default" else "default")
    }

    // ── Storage ─────────────────────────────────────────────────────────────────────────────

    private const val PREFS = "ooustream_player_engine"
    private const val KEY_USER = "user_choice"
    private const val KEY_R_DEFAULT = "remote_default"
    private const val KEY_R_HW = "remote_classic_hardware"
    private const val KEY_R_HW_SET = "remote_classic_hardware_set"
    private const val KEY_R_FORCE = "remote_force_classic"
    private const val KEY_R_UNTIL = "remote_force_until"
    private const val KEY_R_SAVED = "remote_saved"
    private const val KEY_GUARD = "guard_version_code"
    private const val KEY_DEATHS = "vlc_deaths"
    private const val KEY_DEATHS_VERSION = "vlc_deaths_version"

    /** Deaths in a row on the VLC screen that move this device to Classic for this version. */
    const val GUARD_DEATHS = 2

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun resolve(context: Context): Decision = decide(
        Inputs(
            isTv = DeviceUtils.isTV(context),
            selfSignedCerts = NetworkSettings.allowSelfSignedCerts(context),
            hardware = Build.HARDWARE.orEmpty(),
            versionCode = BuildConfig.VERSION_CODE,
            remote = loadRemote(context),
            guardVersionCode = prefs(context).getInt(KEY_GUARD, 0),
            userChoice = userChoice(context),
        )
    )

    fun userChoice(context: Context): PlayerEngine? =
        when (prefs(context).getString(KEY_USER, null)) {
            "vlc" -> PlayerEngine.VLC
            "classic" -> PlayerEngine.CLASSIC
            else -> null
        }

    /** A Settings pick. Picking VLC also lifts the local guard: the person asked for it. */
    fun setUserChoice(context: Context, engine: PlayerEngine) {
        val e = prefs(context).edit().putString(KEY_USER, engine.name.lowercase())
        if (engine == PlayerEngine.VLC) e.remove(KEY_GUARD).putInt(KEY_DEATHS, 0)
        e.apply()
    }

    fun saveRemote(context: Context, config: RemotePlayerConfig?) {
        val e = prefs(context).edit()
        if (config == null) {
            // The block was removed from update.json: go back to built-in behaviour.
            e.remove(KEY_R_SAVED).remove(KEY_R_DEFAULT).remove(KEY_R_HW).remove(KEY_R_HW_SET)
                .remove(KEY_R_FORCE).remove(KEY_R_UNTIL)
        } else {
            e.putBoolean(KEY_R_SAVED, true)
                .putString(KEY_R_DEFAULT, config.default)
                .putBoolean(KEY_R_FORCE, config.forceClassic == true)
                .putInt(KEY_R_UNTIL, config.forceUntilVersionCode ?: 0)
            val hw = config.classicHardware
            if (hw == null) e.putBoolean(KEY_R_HW_SET, false).remove(KEY_R_HW)
            else e.putBoolean(KEY_R_HW_SET, true).putString(KEY_R_HW, hw.joinToString(","))
        }
        e.apply()
    }

    fun loadRemote(context: Context): RemotePlayerConfig? {
        val p = prefs(context)
        if (!p.getBoolean(KEY_R_SAVED, false)) return null
        return RemotePlayerConfig(
            default = p.getString(KEY_R_DEFAULT, null),
            classicHardware = if (p.getBoolean(KEY_R_HW_SET, false))
                p.getString(KEY_R_HW, "").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            else null,
            forceClassic = p.getBoolean(KEY_R_FORCE, false),
            forceUntilVersionCode = p.getInt(KEY_R_UNTIL, 0),
        )
    }

    /**
     * The previous process died while the VLC player was on screen (an ANR, a native crash or a
     * low-memory kill: [com.ooustream.iptv.common.SessionIntegrityTracker] sees all three).
     * Returns true when this death tripped the guard.
     */
    fun noteVlcUncleanExit(context: Context): Boolean {
        val p = prefs(context)
        val v = BuildConfig.VERSION_CODE
        val deaths = (if (p.getInt(KEY_DEATHS_VERSION, 0) == v) p.getInt(KEY_DEATHS, 0) else 0) + 1
        val trip = deaths >= GUARD_DEATHS
        p.edit().putInt(KEY_DEATHS_VERSION, v).putInt(KEY_DEATHS, deaths)
            .apply { if (trip) putInt(KEY_GUARD, v) }
            .commit()
        return trip
    }

    /** The VLC player closed normally: deaths have to be in a row to count. */
    fun noteVlcCleanExit(context: Context) {
        val p = prefs(context)
        if (p.getInt(KEY_DEATHS, 0) != 0) p.edit().putInt(KEY_DEATHS, 0).apply()
    }

    fun guardActive(context: Context): Boolean =
        prefs(context).getInt(KEY_GUARD, 0) == BuildConfig.VERSION_CODE
}
