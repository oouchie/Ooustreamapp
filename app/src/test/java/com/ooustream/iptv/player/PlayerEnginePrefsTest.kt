package com.ooustream.iptv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerEnginePrefsTest {
    private val base = PlayerEnginePrefs.Inputs(
        isTv = true, selfSignedCerts = false, hardware = "mt8696", versionCode = 120,
        remote = null, guardVersionCode = 0, userChoice = null,
    )
    private fun d(i: PlayerEnginePrefs.Inputs) = PlayerEnginePrefs.decide(i)

    @Test fun defaultIsVlc() = assertEquals(PlayerEngine.VLC to "default", d(base).let { it.engine to it.reason })

    @Test fun phoneIsClassic() = assertEquals("phone", d(base.copy(isTv = false, userChoice = PlayerEngine.VLC)).reason)

    @Test fun selfSignedBeatsUserChoice() =
        assertEquals(PlayerEngine.CLASSIC, d(base.copy(selfSignedCerts = true, userChoice = PlayerEngine.VLC)).engine)

    @Test fun builtInBadMtkIsClassicButUserCanPickVlc() {
        assertEquals("classic_hardware", d(base.copy(hardware = "mt8695")).reason)
        assertEquals(PlayerEngine.VLC, d(base.copy(hardware = "MT8167B", userChoice = PlayerEngine.VLC)).engine)
    }

    @Test fun remoteHardwareListReplacesBuiltIn() {
        val r = RemotePlayerConfig(classicHardware = listOf("sun50iw9p1"))
        assertEquals(PlayerEngine.VLC, d(base.copy(hardware = "mt8695", remote = r)).engine)
        assertEquals(PlayerEngine.CLASSIC, d(base.copy(hardware = "sun50iw9p1", remote = r)).engine)
        // An empty list = nobody on Classic by hardware.
        assertEquals(PlayerEngine.VLC, d(base.copy(hardware = "mt8695", remote = RemotePlayerConfig(classicHardware = emptyList()))).engine)
    }

    @Test fun killSwitchBeatsUserChoiceUntilVersion() {
        val r = RemotePlayerConfig(forceClassic = true)
        assertEquals("remote_force", d(base.copy(remote = r, userChoice = PlayerEngine.VLC)).reason)
        val until = RemotePlayerConfig(forceClassic = true, forceUntilVersionCode = 120)
        assertEquals(PlayerEngine.VLC, d(base.copy(remote = until)).engine)
        assertEquals(PlayerEngine.CLASSIC, d(base.copy(remote = until, versionCode = 119)).engine)
    }

    @Test fun guardAppliesOnlyToItsVersionAndBeatsUserChoice() {
        assertEquals("crash_guard", d(base.copy(guardVersionCode = 120, userChoice = PlayerEngine.VLC)).reason)
        assertEquals(PlayerEngine.VLC, d(base.copy(guardVersionCode = 119)).engine)
    }

    @Test fun remoteDefaultClassic() {
        assertEquals("remote_default", d(base.copy(remote = RemotePlayerConfig(default = "classic"))).reason)
        assertEquals(PlayerEngine.VLC, d(base.copy(remote = RemotePlayerConfig(default = "classic"), userChoice = PlayerEngine.VLC)).engine)
    }
}
