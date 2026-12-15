package com.arflix.tv.youtube

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.arflix.tv.util.SecureStorage
import com.arflix.tv.util.settingsDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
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
) {
    // Missing/undecryptable Directfin credentials fail closed instead of falling back to Invidious.
    val baseUrl: String get() = if (directfinSelected) directfin?.origin.orEmpty() else invidiousOrigin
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

internal fun observeYoutubeDeviceSelection(context: Context, profileId: String?): Flow<YoutubeDeviceSelection> =
    context.applicationContext.settingsDataStore.data.map { prefs ->
        val standalone = profileId?.let {
            profileYoutubeOrigin(prefs[profileYoutubeOriginKey(it)], prefs[YoutubeConfigKey])
        }.orEmpty()
        standalone to profileId?.let { prefs[deviceKey(it)] }
    }.distinctUntilChanged().map { (invidious, encrypted) ->
        val connection = profileId?.let { decryptConnection(it, encrypted) }
        Log.i(diagnosticTag, "Restore: profilePresent=${profileId != null} recordPresent=${encrypted != null} credentialReadable=${connection != null} standaloneConfigured=${invidious.isNotEmpty()}")
        YoutubeDeviceSelection(profileId, invidious, encrypted != null, connection)
    }.flowOn(Dispatchers.IO)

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
