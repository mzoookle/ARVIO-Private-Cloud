package com.arflix.tv.youtube

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.JsonParser
import org.json.JSONObject

/** Same atomic timestamp/baseline contract as MusicCloudKeys. Never exports stream URLs. */
internal object YoutubeCloudKeys {
    private val timestampsKey = stringPreferencesKey("cloud_sync_field_ts")
    private val baselineKey = stringPreferencesKey("cloud_sync_field_base")
    fun key(profile: String, field: YoutubeCloudField) = stringPreferencesKey("profile_${profile}_${field.wireName}_v1")
    fun migrated(profile: String) = booleanPreferencesKey("profile_${profile}_youtube_library_migrated_v1")
    private fun canonical(profile: String, field: YoutubeCloudField) = "p:$profile:${field.wireName}"
    private fun parse(raw: String?) = JSONObject(raw ?: "{}")
    fun isField(key: String) = YoutubeCloudField.fromKey(key) != null

    fun read(prefs: Preferences, profile: String): YoutubeLibrary = YoutubeCloudField.entries.fold(YoutubeLibrary()) { acc, field ->
        field.applyTo(acc, decodeYoutubeLibrary(prefs[key(profile, field)]))
    }

    fun save(prefs: MutablePreferences, profile: String, field: YoutubeCloudField, json: String, migrated: Boolean = false) {
        val fieldKey = canonical(profile, field)
        val ts = parse(prefs[timestampsKey]); val base = parse(prefs[baselineKey])
        prefs[key(profile, field)] = json
        ts.put(fieldKey, if (migrated) 1L else maxOf(2L, System.currentTimeMillis(), ts.optLong(fieldKey) + 1))
        base.put(fieldKey, json)
        prefs[timestampsKey] = ts.toString(); prefs[baselineKey] = base.toString()
    }

    private fun validated(field: YoutubeCloudField, raw: String): String? = runCatching {
        val obj = JsonParser.parseString(raw).asJsonObject
        val member = when (field) {
            YoutubeCloudField.SUBSCRIPTIONS -> "subscriptions"
            YoutubeCloudField.HISTORY -> "history"
            YoutubeCloudField.WATCH_LATER -> "watchLater"
            YoutubeCloudField.PLAYLISTS -> "playlists"
            YoutubeCloudField.SPONSOR_CATEGORIES -> "sponsorCategories"
        }
        require(obj.youtubeArray(member) != null)
        if (field == YoutubeCloudField.SPONSOR_CATEGORIES) {
            require(obj.youtubeArray(member)!!.all { it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString in youtubeSponsorCategories })
        }
        encodeYoutubeLibrary(field.slice(decodeYoutubeLibrary(raw)))
    }.getOrNull()

    fun restore(prefs: MutablePreferences, profile: String, field: YoutubeCloudField, raw: String, incoming: JSONObject) {
        val fieldKey = canonical(profile, field)
        val ts = parse(prefs[timestampsKey]); val base = parse(prefs[baselineKey])
        val version = incoming.optLong(fieldKey)
        if (ts.optLong(fieldKey) > version) return
        val json = validated(field, raw) ?: return
        prefs[key(profile, field)] = json
        ts.put(fieldKey, version); base.put(fieldKey, json)
        prefs[timestampsKey] = ts.toString(); prefs[baselineKey] = base.toString()
    }

    /** Union only two untouched Phase 3 imports; real edits (including empty lists) use LWW. */
    fun mergeImports(key: String, a: String, b: String): String? {
        val field = YoutubeCloudField.fromKey(key) ?: return null
        if (a == b) return a
        val first = validated(field, a) ?: return null
        val second = validated(field, b) ?: return null
        return encodeYoutubeLibrary(field.mergeImports(decodeYoutubeLibrary(first), decodeYoutubeLibrary(second)))
    }
}
