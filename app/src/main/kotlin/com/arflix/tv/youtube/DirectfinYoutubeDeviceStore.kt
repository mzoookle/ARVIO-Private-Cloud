package com.arflix.tv.youtube

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import com.arflix.tv.data.repository.CloudSyncScope
import com.arflix.tv.ui.screens.youtube.youtubePlaybackPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.arflix.tv.di.RepositoryAccessEntryPoint
import dagger.hilt.android.EntryPointAccessors
import com.arflix.tv.util.SecureStorage
import com.arflix.tv.util.settingsDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONObject

// Keep one encrypted origin/key pair per adult profile.
private const val diagnosticTag = "ArvioDirectfinYoutube"
private const val alias = "arvio_directfin_youtube_device_v1"
private fun disconnectedKey(id: String) = stringPreferencesKey("youtube_directfin_off_v1:$id")
private fun deviceKey(profileId: String) = stringPreferencesKey("youtube_directfin_device_v1:$profileId")

internal data class YoutubeDeviceSelection(
    val profileId: String?,
    val invidiousOrigin: String = "",
    val directfinSelected: Boolean = false,
    val directfin: DirectfinYoutubeConnection? = null,
    val loading: Boolean = false,
    // The active profile owns presentation/library state; the connection can belong to a parent.
    val ownerProfileId: String? = profileId,
) {
    // Missing/undecryptable Directfin credentials fail closed instead of falling back to Invidious.
    val baseUrl: String get() = if (directfinSelected) directfin?.origin.orEmpty() else invidiousOrigin
    val inherited: Boolean get() = ownerProfileId != null && ownerProfileId != profileId
    // Future account clients must check this, not just whether an API key is available.
    val canUseDirectfinAccount: Boolean get() = !loading && profileId != null &&
        ownerProfileId == profileId && directfinSelected && directfin != null
}

private fun decryptConnection(profileId: String, raw: String?): DirectfinYoutubeConnection? {
    if (!SecureStorage.isEncrypted(raw)) return null
    val json = SecureStorage.decrypt(raw, alias) ?: return null
    return runCatching {
        val record = JSONObject(json)
        require(record.getString("profileId") == profileId)
        DirectfinYoutubeConnection(record.getString("origin"), record.getString("key"))
    }.getOrNull()
}

private data class DeviceConnectionRecord(val ownerId: String, val standalone: String, val encrypted: String?)

internal fun observeYoutubeDeviceSelection(context: Context, profileId: String?): Flow<YoutubeDeviceSelection> {
    val app = context.applicationContext
    val profiles = EntryPointAccessors.fromApplication(app, RepositoryAccessEntryPoint::class.java)
        .profileRepository().profiles
    return combine(profiles, app.settingsDataStore.data) { all, prefs ->
        youtubeConnectionOwners(profileId, all).map { ownerId ->
            DeviceConnectionRecord(ownerId,
                profileYoutubeOrigin(prefs[profileYoutubeOriginKey(ownerId)], prefs[YoutubeConfigKey]),
                prefs[deviceKey(ownerId)])
        }
    }.distinctUntilChanged().map { records ->
        val selected = resolveYoutubeDeviceSelection(profileId, records.map { it.ownerId }) { ownerId ->
            val record = records.first { it.ownerId == ownerId }
            val connection = decryptConnection(ownerId, record.encrypted)
            YoutubeDeviceSelection(ownerId, record.standalone, record.encrypted != null, connection)
        }
        Log.i(diagnosticTag, "Restore: profilePresent=${profileId != null} inherited=${selected.inherited} configured=${selected.baseUrl.isNotEmpty()} directfin=${selected.directfinSelected}")
        selected
    }.distinctUntilChanged { before, after -> sameYoutubeDeviceSelection(before, after) }
        .flowOn(Dispatchers.IO)
}

/** One transaction: never publish the old standalone origin after removing a Directfin key. */
internal suspend fun saveProfileStandaloneYoutube(context: Context, profileId: String, origin: String) {
    require(profileId.isNotBlank())
    val normalized = requireNotNull(YoutubeInstanceCloud.validated(origin))
    context.applicationContext.settingsDataStore.edit { prefs ->
        prefs[profileYoutubeOriginKey(profileId)] = normalized
        prefs.remove(deviceKey(profileId))
        prefs[disconnectedKey(profileId)] = "1"
        YoutubeSettingsSync.stamp(prefs, profileId, YoutubeSettingsSync.INSTANCE, YoutubeSettingsSync.CONNECTION)
    }
    YoutubeSettingsSync.notify(context, profileId)
}

internal suspend fun saveDirectfinDeviceConnection(context: Context, profileId: String, origin: String, key: String) {
    Log.i(diagnosticTag, "Save: started")
    val connection = DirectfinYoutubeConnection(origin, key)
    val json = JSONObject().put("profileId", profileId).put("origin", connection.origin).put("key", key).put("revision", java.util.UUID.randomUUID().toString()).toString()
    val encrypted = kotlinx.coroutines.withContext(Dispatchers.IO) { SecureStorage.encrypt(json, alias) }
    Log.i(diagnosticTag, "Save: encrypted=${SecureStorage.isEncrypted(encrypted)}")
    check(SecureStorage.isEncrypted(encrypted)) { "Could not encrypt Directfin credential" }
    val verified = kotlinx.coroutines.withContext(Dispatchers.IO) { SecureStorage.decrypt(encrypted, alias) == json }
    Log.i(diagnosticTag, "Save: encryptionRoundTrip=$verified")
    check(verified) { "Could not verify encrypted Directfin credential" }
    context.applicationContext.settingsDataStore.edit {
        it[deviceKey(profileId)] = encrypted
        it.remove(disconnectedKey(profileId))
        YoutubeSettingsSync.stamp(it, profileId, YoutubeSettingsSync.CONNECTION)
    }
    YoutubeSettingsSync.notify(context, profileId)
    Log.i(diagnosticTag, "Save: DataStore commit complete")
}

internal suspend fun verifySavedDirectfinDeviceConnection(context: Context, profileId: String, candidate: DirectfinYoutubeConnection) {
    Log.i(diagnosticTag, "Save: verifying existing credential")
    // Do not overwrite a newly replaced/removed credential when an old dialog is open.
    context.applicationContext.settingsDataStore.edit { prefs ->
        val stored = decryptConnection(profileId, prefs[deviceKey(profileId)])
        check(stored != null && stored.sameCredential(candidate)) { "Saved connection changed" }
        YoutubeSettingsSync.stamp(prefs, profileId, YoutubeSettingsSync.CONNECTION)
    }
    YoutubeSettingsSync.notify(context, profileId)
}

internal suspend fun clearDirectfinDeviceConnection(context: Context, profileId: String) {
    context.applicationContext.settingsDataStore.edit {
        it.remove(deviceKey(profileId))
        it[disconnectedKey(profileId)] = "1"
        YoutubeSettingsSync.stamp(it, profileId, YoutubeSettingsSync.CONNECTION)
    }
    YoutubeSettingsSync.notify(context, profileId)
    Log.i(diagnosticTag, "Clear: Directfin record removed")
}

// Versions are written atomically with local changes. Never copy the plaintext key into
// cloud_sync_field_base. Version 1 is a legacy import, below any deliberate edit.
internal object YoutubeSettingsSync {
    const val CONNECTION = "youtubeConnectionJson"
    const val INSTANCE = "youtubeProfileOrigin"
    const val SPONSOR = "youtubeProfileSponsorOrigin"
    const val PLAYBACK = "youtubePlaybackJson"
    private val fields = listOf(CONNECTION, INSTANCE, SPONSOR, PLAYBACK)
    private val versions = stringPreferencesKey("cloud_sync_field_ts")
    private fun playback(id: String) = stringPreferencesKey("youtube_playback_sync_v1:$id")
    fun owns(key: String) = key.startsWith("p:") && fields.any { key.endsWith(":$it") }

    fun stamp(prefs: MutablePreferences, id: String, vararg changed: String) {
        val ts = JSONObject(prefs[versions] ?: "{}")
        for (field in changed) {
            val k = "p:$id:$field"
            ts.put(k, maxOf(System.currentTimeMillis(), ts.optLong(k) + 1))
        }
        prefs[versions] = ts.toString()
    }

    fun notify(context: Context, id: String) {
        EntryPointAccessors.fromApplication(context.applicationContext, RepositoryAccessEntryPoint::class.java)
            .cloudSyncInvalidationBus().markUserDirty(CloudSyncScope.PROFILE_SETTINGS, id, "youtube settings")
    }

    suspend fun savePlayback(context: Context, id: String, fullscreen: Boolean, height: Int?, comments: Boolean) {
        val json = JSONObject().put("startFullscreen", fullscreen).put("quality", height ?: JSONObject.NULL)
            .put("showComments", comments)
        context.applicationContext.settingsDataStore.edit {
            it[playback(id)] = json.toString()
            stamp(it, id, PLAYBACK)
        }
        notify(context, id)
    }

    fun capture(prefs: MutablePreferences, root: JSONObject, ts: JSONObject): Boolean {
        val settings = root.optJSONObject("profileSettingsById") ?: return false
        val profiles = root.optJSONArray("profiles") ?: return false
        var changed = false
        for (index in 0 until profiles.length()) {
            val profile = profiles.optJSONObject(index) ?: continue
            val id = profile.optString("id")
            val target = settings.optJSONObject(id) ?: continue
            fun write(field: String, value: String?) {
                if (value == null) return
                val k = "p:$id:$field"
                if (ts.optLong(k) == 0L) {
                    ts.put(k, 1L)
                    changed = true
                }
                target.put(field, value)
            }
            write(PLAYBACK, prefs[playback(id)])
            if (profile.optBoolean("isKidsProfile")) continue
            write(INSTANCE, prefs[profileYoutubeOriginKey(id)])
            write(SPONSOR, prefs[profileYoutubeSponsorKey(id)])
            val encrypted = prefs[deviceKey(id)]
            if (encrypted != null) {
                val connection = decryptConnection(id, encrypted) ?: continue
                val record = JSONObject(SecureStorage.decrypt(encrypted, alias) ?: continue)
                val revision = record.optString("revision").ifBlank {
                    java.util.UUID.nameUUIDFromBytes(encrypted.toByteArray()).toString()
                }
                val data = JSONObject().put("origin", connection.origin).put("key", record.getString("key"))
                    .put("revision", revision)
                write(CONNECTION, JSONObject().put("backend", "directfin").put("connection", data).toString())
            } else if (prefs[disconnectedKey(id)] != null || (prefs[profileYoutubeOriginKey(id)] != null && !ts.has("p:$id:$CONNECTION"))) {
                write(CONNECTION, """{"backend":"invidious"}""")
            }
        }
        return changed
    }

    fun restore(context: Context, prefs: MutablePreferences, root: JSONObject, id: String, kids: Boolean) {
        val profile = root.optJSONObject("profileSettingsById")?.optJSONObject(id) ?: return
        val incoming = root.optJSONObject("fieldUpdatedAt") ?: return
        val ts = JSONObject(prefs[versions] ?: "{}")
        for (field in fields) {
            if (kids && field != PLAYBACK) continue
            val k = "p:$id:$field"
            val raw = profile.opt(field) as? String ?: continue
            val version = incoming.optLong(k)
            if (version < 1 || version < ts.optLong(k)) continue
            try {
                when (field) {
                    INSTANCE -> prefs[profileYoutubeOriginKey(id)] = YoutubeInstanceCloud.validated(raw) ?: continue
                    SPONSOR -> prefs[profileYoutubeSponsorKey(id)] = YoutubeSponsorCloud.validated(raw) ?: continue
                    CONNECTION -> {
                        val data = JSONObject(raw)
                        when (data.getString("backend")) {
                            "invidious" -> {
                                prefs.remove(deviceKey(id))
                                prefs[disconnectedKey(id)] = "1"
                            }
                            "directfin" -> {
                                val c = data.getJSONObject("connection")
                                val candidate = DirectfinYoutubeConnection(c.getString("origin"), c.getString("key"))
                                val revision = java.util.UUID.fromString(c.getString("revision")).toString()
                                val json = JSONObject().put("profileId", id).put("origin", candidate.origin)
                                    .put("key", c.getString("key")).put("revision", revision).toString()
                                val old = prefs[deviceKey(id)]
                                if (old == null || SecureStorage.decrypt(old, alias) != json) {
                                    val encrypted = SecureStorage.encrypt(json, alias)
                                    check(SecureStorage.isEncrypted(encrypted) && SecureStorage.decrypt(encrypted, alias) == json)
                                    prefs[deviceKey(id)] = encrypted
                                }
                                prefs.remove(disconnectedKey(id))
                            }
                            else -> continue
                        }
                    }
                    PLAYBACK -> {
                        val data = JSONObject(raw)
                        val height = if (data.isNull("quality")) 0 else data.getInt("quality")
                        require(height in listOf(0,144,240,360,480,720,1080,1440,2160))
                        val editor = youtubePlaybackPreferences(context, id).edit()
                            .putBoolean("start_fullscreen", data.getBoolean("startFullscreen"))
                            .putInt("default_quality_height", height)
                        if (!kids) editor.putBoolean("show_comments", data.getBoolean("showComments"))
                        editor.apply()
                        prefs[playback(id)] = raw
                    }
                }
                ts.put(k, version)
            } catch (_: Exception) {
                Log.w(diagnosticTag, "Ignored invalid synced YouTube setting")
            }
        }
        prefs[versions] = ts.toString()
    }
}
