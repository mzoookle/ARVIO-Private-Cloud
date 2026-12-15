package com.arflix.tv.youtube

import android.content.Context
import android.util.Log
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

// Deliberately not an ARVIO Cloud field. Keep one encrypted origin/key pair per adult profile.
private const val diagnosticTag = "ArvioDirectfinYoutube"
private const val alias = "arvio_directfin_youtube_device_v1"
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
    }
}

internal suspend fun saveDirectfinDeviceConnection(context: Context, profileId: String, origin: String, key: String) {
    Log.i(diagnosticTag, "Save: started")
    val connection = DirectfinYoutubeConnection(origin, key)
    val json = JSONObject().put("profileId", profileId).put("origin", connection.origin).put("key", key).toString()
    val encrypted = kotlinx.coroutines.withContext(Dispatchers.IO) { SecureStorage.encrypt(json, alias) }
    Log.i(diagnosticTag, "Save: encrypted=${SecureStorage.isEncrypted(encrypted)}")
    check(SecureStorage.isEncrypted(encrypted)) { "Could not encrypt Directfin credential" }
    val verified = kotlinx.coroutines.withContext(Dispatchers.IO) { SecureStorage.decrypt(encrypted, alias) == json }
    Log.i(diagnosticTag, "Save: encryptionRoundTrip=$verified")
    check(verified) { "Could not verify encrypted Directfin credential" }
    context.applicationContext.settingsDataStore.edit { it[deviceKey(profileId)] = encrypted }
    Log.i(diagnosticTag, "Save: DataStore commit complete")
}

internal suspend fun verifySavedDirectfinDeviceConnection(context: Context, profileId: String, candidate: DirectfinYoutubeConnection) {
    Log.i(diagnosticTag, "Save: verifying existing credential")
    // Do not overwrite a newly replaced/removed credential when an old dialog is open.
    context.applicationContext.settingsDataStore.edit { prefs ->
        val stored = decryptConnection(profileId, prefs[deviceKey(profileId)])
        check(stored != null && stored.sameCredential(candidate)) { "Saved connection changed" }
    }
}

internal suspend fun clearDirectfinDeviceConnection(context: Context, profileId: String) {
    context.applicationContext.settingsDataStore.edit { it.remove(deviceKey(profileId)) }
    Log.i(diagnosticTag, "Clear: Directfin record removed")
}
