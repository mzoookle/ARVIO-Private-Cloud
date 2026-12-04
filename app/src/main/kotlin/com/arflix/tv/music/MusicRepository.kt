package com.arflix.tv.music

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.arflix.tv.data.repository.CloudSyncInvalidationBus
import com.arflix.tv.data.repository.CloudSyncScope
import com.arflix.tv.data.repository.ProfileManager
import com.arflix.tv.util.resolveAppLanguage
import com.arflix.tv.util.settingsDataStore
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Device ID and pre-sync legacy music data remain local. */
private val Context.musicDataStore: DataStore<Preferences> by preferencesDataStore(name = "music_server")

/**
 * The music the user keeps per profile, in the synced settings so the cloud sync carries it to
 * their other devices: music addons, liked songs, favourite albums and playlists.
 */
object MusicCloudKeys {
    const val SERVER_FIELD = "musicServerConfigJson"
    fun server(profileId: String) = stringPreferencesKey("profile_${profileId}_music_server_v1")
    private val timestampsKey = stringPreferencesKey("cloud_sync_field_ts")
    private val baselineKey = stringPreferencesKey("cloud_sync_field_base")
    private fun fieldKey(profileId: String) = "p:$profileId:$SERVER_FIELD"
    private fun parse(raw: String?) = runCatching { JSONObject(raw ?: "{}") }.getOrDefault(JSONObject())

    // Explicit user edits, including the first connection, must have a timestamp.
    fun saveServer(prefs: MutablePreferences, profileId: String, json: String) {
        val key = fieldKey(profileId)
        val timestamps = parse(prefs[timestampsKey])
        val baseline = parse(prefs[baselineKey])
        prefs[server(profileId)] = json
        timestamps.put(key, maxOf(System.currentTimeMillis(), timestamps.optLong(key) + 1))
        baseline.put(key, json)
        prefs[timestampsKey] = timestamps.toString()
        prefs[baselineKey] = baseline.toString()
    }

    fun restoreServer(prefs: MutablePreferences, profileId: String, json: String, incoming: JSONObject) {
        val key = fieldKey(profileId)
        if (parse(prefs[timestampsKey]).optLong(key) > incoming.optLong(key)) return
        prefs[server(profileId)] = json
    }

    fun isServerField(key: String) = key.startsWith("p:") && key.endsWith(":$SERVER_FIELD")

    fun addons(profileId: String) = stringPreferencesKey("profile_${profileId}_music_addons_v1")
    fun collections(profileId: String) = stringPreferencesKey("profile_${profileId}_music_collections_v1")
    /** The artists the profile listened to and its music searches ([MusicTaste]). */
    fun taste(profileId: String) = stringPreferencesKey("profile_${profileId}_music_taste_v1")
}

/** The sources the Music tab plays from. */
data class MusicLibrary(
    val server: MusicServerConfig? = null,
    val addons: List<MusicAddon> = emptyList(),
    /** The app language, which names the Music home's rows (the device's country picks the charts). */
    val language: String = "en-US",
) {
    val isEmpty: Boolean get() = server == null && addons.isEmpty()
}

/**
 * The user's music sources (their own server and music addons): saving them and handing out
 * one client for all of them.
 */
@Singleton
class MusicRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileManager: ProfileManager,
    private val invalidationBus: CloudSyncInvalidationBus,
) {
    private val configKey = stringPreferencesKey("server_v1")
    private val deviceIdKey = stringPreferencesKey("device_id")
    private val gson = Gson()

    /**
     * Its own client: a home server is often a LAN address or a .local name, which the app's
     * shared client (with DNS over HTTPS) cannot resolve, and its URLs carry the login token.
     */
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val addonsKey = stringPreferencesKey("addons_v1")

    // Do not automatically import the old device-wide login into arbitrary profiles.
    // An explicit connection on one profile replaces it with a scoped, synced login.
    val config: Flow<MusicServerConfig?> = combine(profileManager.currentProfileId, context.settingsDataStore.data) { profileId, prefs ->
        prefs[MusicCloudKeys.server(profileId)]?.let { json ->
            runCatching { gson.fromJson(json, MusicServerConfig::class.java) }.getOrNull()
        }
    }.distinctUntilChanged()

    private val language: Flow<String> = combine(profileManager.currentProfileId, context.settingsDataStore.data) { profileId, settings ->
        resolveAppLanguage(settings, profileId)
    }.distinctUntilChanged()

    // Before music synced, addons and collections lived on the device only; a profile without its
    // own synced copy yet still sees those until its first change saves one.
    val addons: Flow<List<MusicAddon>> = combine(
        profileManager.currentProfileId, context.settingsDataStore.data, context.musicDataStore.data,
    ) { profileId, settings, device -> decodeAddons(settings[MusicCloudKeys.addons(profileId)] ?: device[addonsKey]) }
        .distinctUntilChanged()

    /** Everything the Music tab plays from: the user's server and their music addons. */
    val library: Flow<MusicLibrary> = combine(config, addons, language) { server, addons, language -> MusicLibrary(server, addons, language) }
        .distinctUntilChanged()

    private fun decodeAddons(json: String?): List<MusicAddon> = runCatching {
        gson.fromJson(json ?: "[]", Array<MusicAddon>::class.java)?.toList().orEmpty()
            .filter { !it.baseUrl.isNullOrBlank() }
    }.getOrDefault(emptyList())

    private var cached: Pair<MusicLibrary, MusicSource>? = null

    fun sourceFor(library: MusicLibrary): MusicSource? {
        if (library.isEmpty) return null
        cached?.let { (saved, source) -> if (saved == library) return source }
        val keys = mutableListOf<String>()
        val sources = mutableListOf<MusicSource>().apply {
            library.server?.let { server ->
                keys += SERVER_KEY
                add(
                    when (server.type) {
                        MusicServerType.SUBSONIC -> SubsonicSource(http, server)
                        MusicServerType.JELLYFIN -> JellyfinMusicSource(http, server)
                    }
                )
            }
            library.addons.forEach { addon ->
                keys += addon.id.ifBlank { addon.baseUrl }
                add(
                    if (addon.protocol == EclipseAddonSource.PROTOCOL) EclipseAddonSource(http, addon)
                    else MusicAddonSource(http, addon)
                )
            }
        }
        // The charts come last, so the user's own sources keep their place in ids and search.
        keys += ChartsSource.KEY
        sources += ChartsSource(
            http, library.language, context.cacheDir,
            deviceCountry = DeviceCountry.detect(context),
            taste = { taste.first() },
        )
        val source = CompositeMusicSource(sources, keys)
        cached = library to source
        return source
    }

    suspend fun currentSource(): MusicSource? = sourceFor(library.first())

    /** Latin artist names for a query typed in another script; see [MusicNameLookup]. */
    suspend fun latinNames(query: String): List<String> = MusicNameLookup.latinNames(http, query)

    private val collectionsKey = stringPreferencesKey("collections_v1")

    /** Liked songs, favourite albums and the user's playlists, per profile and synced. */
    val collections: Flow<MusicCollections> = combine(
        profileManager.currentProfileId, context.settingsDataStore.data, context.musicDataStore.data,
    ) { profileId, settings, device -> decodeCollections(settings[MusicCloudKeys.collections(profileId)] ?: device[collectionsKey]) }
        .distinctUntilChanged()

    private fun decodeCollections(json: String?): MusicCollections = json?.let {
        runCatching { gson.fromJson(it, MusicCollections::class.java)?.sanitized() }.getOrNull()
    } ?: MusicCollections()

    /** What the profile listens to and searches for; the Music home's personal rows come from it. */
    val taste: Flow<MusicTaste> = combine(profileManager.currentProfileId, context.settingsDataStore.data) { profileId, settings ->
        decodeTaste(settings[MusicCloudKeys.taste(profileId)])
    }.distinctUntilChanged()

    private fun decodeTaste(json: String?): MusicTaste = json?.let {
        runCatching { gson.fromJson(it, MusicTaste::class.java)?.sanitized() }.getOrNull()
    } ?: MusicTaste()

    private suspend fun updateTaste(reason: String, transform: (MusicTaste) -> MusicTaste) {
        val profileId = profileManager.getProfileIdSync()
        var changed = false
        context.settingsDataStore.edit { prefs ->
            val key = MusicCloudKeys.taste(profileId)
            val before = decodeTaste(prefs[key])
            val after = transform(before)
            if (after != before) {
                prefs[key] = gson.toJson(after)
                changed = true
            }
        }
        if (changed) invalidationBus.markUserDirty(CloudSyncScope.PROFILE_SETTINGS, profileId, reason)
    }

    /** A song was listened to (half of it, or four minutes). */
    suspend fun recordPlay(track: MusicTrack) = updateTaste("music history") { it.recordPlay(track, System.currentTimeMillis()) }

    /** Synced lyrics for the player, from LRCLIB. */
    val lyrics: LyricsSource by lazy { LyricsSource(http) }

    /** A music search the user stayed on. */
    suspend fun recordSearch(query: String) = updateTaste("music search") { it.recordSearch(query, System.currentTimeMillis()) }

    /** A file the user picked: its name (which tells the format) and its bytes. */
    fun readDocument(uri: android.net.Uri): Pair<String, ByteArray> {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw MusicServerException("Could not read $name")
        return name to bytes
    }

    suspend fun updateCollections(transform: (MusicCollections) -> MusicCollections) {
        val profileId = profileManager.getProfileIdSync()
        val device = context.musicDataStore.data.first()[collectionsKey]
        context.settingsDataStore.edit { prefs ->
            val key = MusicCloudKeys.collections(profileId)
            prefs[key] = gson.toJson(transform(decodeCollections(prefs[key] ?: device)))
        }
        invalidationBus.markUserDirty(CloudSyncScope.PROFILE_SETTINGS, profileId, "music collections")
    }

    /** Reads the addon's manifest and adds it; adding the same addon again refreshes it. */
    suspend fun addAddon(url: String): MusicAddon {
        val addon = MusicAddonSource.install(http, url)
        editAddons { current -> current.filter { it.baseUrl != addon.baseUrl && it.id != addon.id } + addon }
        return addon
    }

    suspend fun removeAddon(baseUrl: String) {
        editAddons { current -> current.filter { it.baseUrl != baseUrl } }
    }

    private suspend fun editAddons(transform: (List<MusicAddon>) -> List<MusicAddon>) {
        val profileId = profileManager.getProfileIdSync()
        val device = context.musicDataStore.data.first()[addonsKey]
        context.settingsDataStore.edit { prefs ->
            val key = MusicCloudKeys.addons(profileId)
            prefs[key] = gson.toJson(transform(decodeAddons(prefs[key] ?: device)))
        }
        invalidationBus.markUserDirty(CloudSyncScope.PROFILE_SETTINGS, profileId, "music addons")
    }

    /** Checks the login against the server and saves it only when it works. */
    suspend fun connect(type: MusicServerType, url: String, username: String, password: String): MusicServerConfig {
        val profileId = profileManager.getProfileIdSync()
        val baseUrl = normalizeServerUrl(url)
        if (baseUrl.isEmpty()) throw MusicServerException("Enter the server address")
        val config = when (type) {
            MusicServerType.SUBSONIC -> {
                val (token, salt) = SubsonicSource.credentials(password)
                MusicServerConfig(type, baseUrl, username.trim(), token, salt).also {
                    SubsonicSource(http, it).ping()
                }
            }
            MusicServerType.JELLYFIN -> {
                val deviceId = deviceId()
                val (token, userId) = JellyfinMusicSource.signIn(http, baseUrl, username.trim(), password, deviceId)
                MusicServerConfig(type, baseUrl, username.trim(), token, userId = userId, deviceId = deviceId)
            }
        }
        if (profileManager.getProfileIdSync() != profileId) throw MusicServerException("Profile changed during login; try again")
        context.settingsDataStore.edit { MusicCloudKeys.saveServer(it, profileId, gson.toJson(config)) }
        context.musicDataStore.edit { it.remove(configKey) }
        invalidationBus.markUserDirty(CloudSyncScope.PROFILE_SETTINGS, profileId, "music server connected")
        return config
    }

    suspend fun disconnect() {
        val profileId = profileManager.getProfileIdSync()
        // A JSON null string is a timestamped deletion, not an omitted legacy field.
        context.settingsDataStore.edit { MusicCloudKeys.saveServer(it, profileId, "null") }
        context.musicDataStore.edit { it.remove(configKey) }
        invalidationBus.markUserDirty(CloudSyncScope.PROFILE_SETTINGS, profileId, "music server disconnected")
    }

    companion object {
        const val SERVER_KEY = "server"
    }

    private suspend fun deviceId(): String {
        context.musicDataStore.data.first()[deviceIdKey]?.let { return it }
        val id = "arvio-" + UUID.randomUUID().toString()
        context.musicDataStore.edit { it[deviceIdKey] = id }
        return id
    }
}
