package com.arflix.tv.youtube

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.datastore.preferences.core.stringPreferencesKey
import com.arflix.tv.data.repository.CloudSyncScope
import com.arflix.tv.di.RepositoryAccessEntryPoint
import com.arflix.tv.util.settingsDataStore
import dagger.hilt.android.EntryPointAccessors
import org.json.JSONObject

/** Global to the account, not a profile library field. Missing means legacy; empty means disabled. */
internal val SponsorConfigKey = stringPreferencesKey("youtube_sponsorblock_origin_v2")

internal object YoutubeSponsorCloud {
    const val FIELD = "youtubeSponsorBlockUrl"
    const val KEY = "g:$FIELD"
    private val timestampsKey = stringPreferencesKey("cloud_sync_field_ts")
    private val baselineKey = stringPreferencesKey("cloud_sync_field_base")
    private fun parse(raw: String?) = JSONObject(raw ?: "{}")

    fun validated(raw: String?): String? = when (raw) {
        null -> null
        "" -> ""
        else -> normalizeSponsorOrigin(raw)
    }

    // Equal-version conflicts (including different Phase 7b imports) resolve identically on push and pull.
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
        prefs[SponsorConfigKey] = value // Explicit disable must survive sync, unlike an absent preference.
        ts.put(KEY, maxOf(2L, System.currentTimeMillis(), ts.optLong(KEY) + 1))
        base.put(KEY, value)
        prefs[timestampsKey] = ts.toString()
        prefs[baselineKey] = base.toString()
    }

    /** Export an existing device URL as a low-priority migration; never invent a default. */
    fun capture(prefs: MutablePreferences, root: JSONObject, ts: JSONObject, base: JSONObject): Boolean {
        val value = validated(prefs[SponsorConfigKey]) ?: return false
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
        val current = validated(prefs[SponsorConfigKey])
        if (otherWins(value, version, current, ts.optLong(KEY))) {
            Log.w("ArvioSponsorBlockSync", "Instance restore skipped: newer local value")
            return
        }
        if (current != value) Log.w("ArvioSponsorBlockSync", "Instance restored: enabled=${value.isNotEmpty()} version=$version")
        val base = parse(prefs[baselineKey])
        prefs[SponsorConfigKey] = value
        ts.put(KEY, version)
        base.put(KEY, value)
        prefs[timestampsKey] = ts.toString()
        prefs[baselineKey] = base.toString()
    }
}

internal suspend fun saveYoutubeSponsorOrigin(context: Context, url: String) {
    val app = context.applicationContext
    val bus = EntryPointAccessors.fromApplication(app, RepositoryAccessEntryPoint::class.java)
        .cloudSyncInvalidationBus()
    app.settingsDataStore.edit { YoutubeSponsorCloud.save(it, url) }
    bus.markUserDirty(CloudSyncScope.ACCOUNT, reason = "youtube sponsorblock")
    Log.w("ArvioSponsorBlockSync", "Instance saved: enabled=${url.isNotEmpty()}; cloud sync requested")
}

/** Phase 7b migration: only an existing explicit preference is imported, at version 1. */
internal suspend fun migrateYoutubeSponsorOrigin(context: Context): Boolean {
    val app = context.applicationContext
    if (app.settingsDataStore.data.first()[SponsorConfigKey] != null) return false
    val legacy = app.getSharedPreferences("arvio_youtube_sponsorblock_v1", Context.MODE_PRIVATE)
    if (!legacy.contains("origin")) return false
    val value = YoutubeSponsorCloud.validated(legacy.getString("origin", "")) ?: return false
    var migrated = false
    app.settingsDataStore.edit { prefs ->
        if (prefs[SponsorConfigKey] == null) {
            prefs[SponsorConfigKey] = value
            val tsKey = stringPreferencesKey("cloud_sync_field_ts")
            val baseKey = stringPreferencesKey("cloud_sync_field_base")
            val ts = JSONObject(prefs[tsKey] ?: "{}")
            val base = JSONObject(prefs[baseKey] ?: "{}")
            ts.put(YoutubeSponsorCloud.KEY, 1L)
            base.put(YoutubeSponsorCloud.KEY, value)
            prefs[tsKey] = ts.toString()
            prefs[baseKey] = base.toString()
            migrated = true
        }
    }
    return migrated
}

internal fun youtubeSponsorOrigin(context: Context) = flow {
    val app = context.applicationContext
    if (migrateYoutubeSponsorOrigin(app)) {
        EntryPointAccessors.fromApplication(app, RepositoryAccessEntryPoint::class.java)
            .cloudSyncInvalidationBus().markUserDirty(CloudSyncScope.ACCOUNT, reason = "youtube sponsorblock migration")
    }
    emitAll(app.settingsDataStore.data.map { YoutubeSponsorCloud.validated(it[SponsorConfigKey]).orEmpty() }.distinctUntilChanged())
}
