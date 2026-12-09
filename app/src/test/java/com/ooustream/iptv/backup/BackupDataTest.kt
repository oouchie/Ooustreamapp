package com.ooustream.iptv.backup

import com.google.gson.Gson
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A restore replaces what is on the device, so a backup with nothing in it must be refused. */
class BackupDataTest {

    private val gson = Gson()

    @Test fun `an empty object has no content`() {
        assertFalse(BackupData.hasContent(gson.fromJson("{}", BackupData::class.java)))
    }

    @Test fun `explicit nulls have no content and do not throw`() {
        val data = gson.fromJson("""{"favorites":null,"watchProgress":null}""", BackupData::class.java)
        assertFalse(BackupData.hasContent(data))
    }

    @Test fun `empty lists have no content`() {
        val data = gson.fromJson("""{"version":2,"favorites":[],"watchProgress":[]}""", BackupData::class.java)
        assertFalse(BackupData.hasContent(data))
    }

    @Test fun `one favorite is content`() {
        val json = """{"version":2,"favorites":[{"id":"vod_5","streamId":5,"type":"vod","name":"A",
            "icon":null,"categoryId":"3","extra":"mkv","createdAt":1}],"watchProgress":[]}"""
        assertTrue(BackupData.hasContent(gson.fromJson(json, BackupData::class.java)))
    }
}
