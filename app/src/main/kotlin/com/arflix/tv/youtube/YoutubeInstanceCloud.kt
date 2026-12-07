package com.arflix.tv.youtube

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.arflix.tv.data.repository.CloudSyncScope
import com.arflix.tv.di.RepositoryAccessEntryPoint
import com.arflix.tv.util.settingsDataStore
import dagger.hilt.android.EntryPointAccessors
import org.json.JSONObject

/** Global to the account, not a profile library field. Missing means legacy; empty means disabled. */
internal object YoutubeInstanceCloud {
    const val FIELD = "youtubeInstanceUrl"
    const val KEY = "g:$FIELD"
    private val timestampsKey = stringPreferencesKey("cloud_sync_field_ts")
    private val baselineKey = stringPreferencesKey("cloud_sync_field_base")
    private fun parse(raw: String?) = JSONObject(raw ?: "{}")

    fun validated(raw: String?): String? = when (raw) {
        null -> null
        "" -> ""
        else -> normalizeYoutubeOrigin(raw)
    }

    // Equal-version conflicts (including different Phase 1 imports) resolve identically on push and pull.
    fun otherWins(base: String?, baseTs: Long, other: String?, otherTs: Long): Boolean {
        if (other == null) return false
        if (base == null) return true
        if (otherTs != baseTs) return otherTs > baseTs
        // On an exact timestamp tie, prefer explicit disable; otherwise use a stable ordering.
        return other != base && (other.isEmpty() || (base.isNotEmpty() && other > base))
    }

    fun save(prefs: MutablePreferences, url: String) {
        val value = requireNotNull(validated(url))
        val ts = parse(prefs[timestampsKey])
        val base = parse(prefs[baselineKey])
        prefs[YoutubeConfigKey] = value // Explicit disable must survive sync, unlike an absent preference.
        ts.put(KEY, maxOf(2L, System.currentTimeMillis(), ts.optLong(KEY) + 1))
        base.put(KEY, value)
        prefs[timestampsKey] = ts.toString()
        prefs[baselineKey] = base.toString()
    }

    /** Export an existing device URL as a low-priority migration; never invent a default. */
    fun capture(prefs: MutablePreferences, root: JSONObject, ts: JSONObject, base: JSONObject): Boolean {
        val value = validated(prefs[YoutubeConfigKey]) ?: return false
        root.put(FIELD, value)
        if (ts.optLong(KEY) > 0L && base.has(KEY)) return false
        ts.put(KEY, maxOf(1L, ts.optLong(KEY)))
        base.put(KEY, value)
        return true
    }

    fun restore(prefs: MutablePreferences, root: JSONObject) {
        val value = validated(root.opt(FIELD) as? String) ?: return
        val version = root.optJSONObject("fieldUpdatedAt")?.optLong(KEY) ?: 0L
        val ts = parse(prefs[timestampsKey])
        val current = validated(prefs[YoutubeConfigKey])
        if (otherWins(value, version, current, ts.optLong(KEY))) {
            Log.w("ArvioYoutubeSync", "Instance restore skipped: newer local value")
            return
        }
        if (current != value) Log.w("ArvioYoutubeSync", "Instance restored: enabled=${value.isNotEmpty()} version=$version")
        val base = parse(prefs[baselineKey])
        prefs[YoutubeConfigKey] = value
        ts.put(KEY, version)
        base.put(KEY, value)
        prefs[timestampsKey] = ts.toString()
        prefs[baselineKey] = base.toString()
    }
}

internal suspend fun saveYoutubeInstance(context: Context, url: String) {
    val app = context.applicationContext
    val bus = EntryPointAccessors.fromApplication(app, RepositoryAccessEntryPoint::class.java)
        .cloudSyncInvalidationBus()
    app.settingsDataStore.edit { YoutubeInstanceCloud.save(it, url) }
    bus.markUserDirty(CloudSyncScope.ACCOUNT, reason = "youtube instance")
    Log.w("ArvioYoutubeSync", "Instance saved: enabled=${url.isNotEmpty()}; cloud sync requested")
}
