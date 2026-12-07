package com.arflix.tv.youtube

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class YoutubeInstanceCloudTest {
    private val a = "https://a.example.net"
    private val b = "https://b.example.net"
    private val key = YoutubeInstanceCloud.KEY
    private val field = YoutubeInstanceCloud.FIELD
    private val timestamps = stringPreferencesKey("cloud_sync_field_ts")
    private val baseline = stringPreferencesKey("cloud_sync_field_base")
    private fun snapshot(value: String, version: Long) = JSONObject()
        .put(field, value).put("fieldUpdatedAt", JSONObject().put(key, version))

    @Test fun freshDeviceDoesNotExportAnEmptyDefault() {
        val root = JSONObject()
        assertFalse(YoutubeInstanceCloud.capture(mutablePreferencesOf(), root, JSONObject(), JSONObject()))
        assertFalse(root.has(field))
    }

    @Test fun legacyConfiguredUrlMigratesWithoutFreshEditTimestamp() {
        val prefs = mutablePreferencesOf(YoutubeConfigKey to a)
        val root = JSONObject(); val ts = JSONObject(); val base = JSONObject()
        assertTrue(YoutubeInstanceCloud.capture(prefs, root, ts, base))
        assertEquals(a, root.getString(field))
        assertEquals(1L, ts.getLong(key))
        assertEquals(a, base.getString(key))
        assertFalse(YoutubeInstanceCloud.capture(prefs, root, ts, base))
    }

    @Test fun explicitSaveAndDisableHaveIndependentVersions() {
        val prefs = mutablePreferencesOf()
        YoutubeInstanceCloud.save(prefs, a)
        val first = JSONObject(prefs[timestamps]!!).getLong(key)
        YoutubeInstanceCloud.save(prefs, "")
        assertEquals("", prefs[YoutubeConfigKey])
        assertTrue(JSONObject(prefs[timestamps]!!).getLong(key) > first)
        assertEquals("", JSONObject(prefs[baseline]!!).getString(key))
        val root = JSONObject()
        YoutubeInstanceCloud.capture(prefs, root, JSONObject(prefs[timestamps]!!), JSONObject(prefs[baseline]!!))
        assertEquals("", root.getString(field))
    }

    @Test fun newerCloudValueRestoresAndLegacyOrInvalidDoesNotClearIt() {
        val prefs = mutablePreferencesOf()
        YoutubeInstanceCloud.restore(prefs, snapshot(a, 100))
        YoutubeInstanceCloud.restore(prefs, JSONObject())
        YoutubeInstanceCloud.restore(prefs, snapshot("https://user:secret@example.net", 200))
        assertEquals(a, prefs[YoutubeConfigKey])
        YoutubeInstanceCloud.restore(prefs, snapshot(b, 101))
        assertEquals(b, prefs[YoutubeConfigKey])
        YoutubeInstanceCloud.restore(prefs, snapshot("", 102))
        assertEquals("", prefs[YoutubeConfigKey])
        YoutubeInstanceCloud.restore(prefs, snapshot(b, 101))
        assertEquals("", prefs[YoutubeConfigKey])
    }

    @Test fun newerLocalEditCannotBeOverwritten() {
        val prefs = mutablePreferencesOf()
        YoutubeInstanceCloud.save(prefs, a)
        YoutubeInstanceCloud.restore(prefs, snapshot(b, 1))
        assertEquals(a, prefs[YoutubeConfigKey])
    }

    @Test fun tiesConvergeAndPreferDisable() {
        assertTrue(YoutubeInstanceCloud.otherWins(a, 1, b, 1))
        assertFalse(YoutubeInstanceCloud.otherWins(b, 1, a, 1))
        assertTrue(YoutubeInstanceCloud.otherWins(b, 2, "", 2))
        assertFalse(YoutubeInstanceCloud.otherWins("", 2, b, 2))
        assertTrue(YoutubeInstanceCloud.otherWins("", 2, b, 3))
        assertFalse(YoutubeInstanceCloud.otherWins(a, 2, null, 100))
    }
}
