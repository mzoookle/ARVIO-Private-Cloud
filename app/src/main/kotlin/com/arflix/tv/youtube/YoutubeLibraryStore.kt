package com.arflix.tv.youtube

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.arflix.tv.data.repository.CloudSyncScope
import com.arflix.tv.di.RepositoryAccessEntryPoint
import com.arflix.tv.util.settingsDataStore
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Retained as a read-only migration source for installations with Phase 3 data.
private val Context.youtubeLibraryDataStore by preferencesDataStore(name = "invidious_library_v1")

// Keep close/background checkpoints alive after the screen's coroutine scope is cancelled.
// Main.immediate + mutex serializes events in the order issued by the Media3 main-thread listener.
private val youtubeCheckpointScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private val youtubeCheckpointMutex = Mutex()

internal class YoutubeLibraryStore(private val context: Context, private val profileId: String) {
    private val app = context.applicationContext
    private val store = app.settingsDataStore
    private fun invalidate() = EntryPointAccessors.fromApplication(app, RepositoryAccessEntryPoint::class.java)
        .cloudSyncInvalidationBus().markUserDirty(CloudSyncScope.PROFILE_SETTINGS, profileId, "youtube library")

    val library = flow {
        if (migrateYoutubeLibraries(app, listOf(profileId))) invalidate()
        emitAll(store.data.map { YoutubeCloudKeys.read(it, profileId) }.distinctUntilChanged())
    }
    fun recordPlayback(video: YoutubeVideo, resume: YoutubeResume, first: Boolean) {
        youtubeCheckpointScope.launch {
            try {
                youtubeCheckpointMutex.withLock { update { it.checkpoint(video, resume, first) } }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { android.util.Log.w("ArvioInvidious", "Could not save YouTube playback checkpoint") }
        }
    }
    suspend fun update(transform: (YoutubeLibrary) -> YoutubeLibrary) {
        val migrated = migrateYoutubeLibraries(app, listOf(profileId))
        var changed = false
        store.edit { prefs ->
            val before = YoutubeCloudKeys.read(prefs, profileId)
            val after = transform(before)
            for (field in YoutubeCloudField.entries) {
                if (field.slice(before) != field.slice(after)) {
                    YoutubeCloudKeys.save(prefs, profileId, field, encodeYoutubeLibrary(field.slice(after)))
                    changed = true
                }
            }
        }
        if (changed || migrated) invalidate()
    }
}

/** Import each existing profile once; do not overwrite any field already restored from cloud. */
internal suspend fun migrateYoutubeLibraries(context: Context, profileIds: List<String>): Boolean {
    val settings = context.settingsDataStore
    val existing = settings.data.first()
    val pending = profileIds.distinct().filterNot { existing[YoutubeCloudKeys.migrated(it)] == true }
    if (pending.isEmpty()) return false
    val legacy = context.youtubeLibraryDataStore.data.first()
    var changed = false
    settings.edit { prefs ->
        for (id in pending) {
            if (prefs[YoutubeCloudKeys.migrated(id)] == true) continue
            val old = legacy[stringPreferencesKey("profile_$id")]?.let(::decodeYoutubeLibrary)
            if (old != null) for (field in YoutubeCloudField.entries) {
                val slice = field.slice(old)
                if (prefs[YoutubeCloudKeys.key(id, field)] == null && slice != YoutubeLibrary()) {
                    // Migration is older than any actual Phase 4 user edit, including deletions.
                    YoutubeCloudKeys.save(prefs, id, field, encodeYoutubeLibrary(slice), migrated = true)
                    changed = true
                }
            }
            prefs[YoutubeCloudKeys.migrated(id)] = true
        }
    }
    return changed
}

// Explicit JSON field names avoid reflection/R8 issues. Never store resolved media URLs.
internal fun encodeYoutubeLibrary(library: YoutubeLibrary): String {
    fun video(v: YoutubeVideo, history: Boolean = false) = JsonObject().apply {
        addProperty("videoId", v.id); addProperty("title", v.title); addProperty("author", v.author)
        v.durationSeconds?.let { addProperty("lengthSeconds", it) }
        v.published?.let { addProperty("published", it) }; addProperty("liveNow", v.live); v.authorId?.let { addProperty("authorId", it) }
        if (history && !v.live) v.resume?.let { resume ->
            addProperty("resumePositionMs", resume.positionMs)
            resume.durationMs?.let { addProperty("resumeDurationMs", it) }
        }
    }
    fun videos(list: List<YoutubeVideo>, history: Boolean = false) = JsonArray().apply { list.forEach { add(video(it, history)) } }
    return JsonObject().apply {
        add("subscriptions", JsonArray().apply { library.subscriptions.forEach { c -> add(JsonObject().apply { addProperty("id", c.id); addProperty("name", c.name) }) } })
        library.sponsorCategories?.let { categories -> add("sponsorCategories", JsonArray().apply { canonicalSponsorCategories(categories).forEach { add(it) } }) }
        add("history", videos(library.history, history = true)); add("watchLater", videos(library.watchLater))
        add("playlists", JsonArray().apply { library.playlists.forEach { p -> add(JsonObject().apply {
            addProperty("id", p.id); addProperty("name", p.name); add("videos", videos(p.videos))
        }) } })
    }.toString()
}

internal fun decodeYoutubeLibrary(raw: String?): YoutubeLibrary {
    if (raw == null) return YoutubeLibrary()
    val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrElse { throw IOException("Invalid local YouTube library") }
    fun objects(obj: JsonObject, key: String) = obj.youtubeArray(key)?.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }.orEmpty()
    fun exactLong(obj: JsonObject, key: String): Long? = obj.get(key)
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toLongOrNull()
    fun videos(obj: JsonObject, key: String, max: Int) = objects(obj, key).mapNotNull { item ->
        parseYoutubeVideo(item)?.let { video ->
            if (key == "history" && !video.live) video.copy(resume = validatedYoutubeResume(
                exactLong(item, "resumePositionMs"), exactLong(item, "resumeDurationMs"))) else video
        }
    }.distinctBy { it.id }.take(max)
    return YoutubeLibrary(
        sponsorCategories = root.youtubeArray("sponsorCategories")?.let { canonicalSponsorCategories(it.mapNotNull { item -> item.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString }) },
        subscriptions = objects(root, "subscriptions").mapNotNull { c ->
            val id = c.youtubeString("id")?.takeIf(youtubeChannelId::matches) ?: return@mapNotNull null
            YoutubeChannel(id, c.youtubeString("name").orEmpty().take(200))
        }.distinctBy { it.id }.take(200),
        history = videos(root, "history", 200), watchLater = videos(root, "watchLater", 100),
        playlists = objects(root, "playlists").mapNotNull { p ->
            val id = p.youtubeString("id")?.takeIf { it.length in 1..80 } ?: return@mapNotNull null
            val name = p.youtubeString("name")?.take(80)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            YoutubePlaylist(id, name, videos(p, "videos", 100))
        }.distinctBy { it.id }.take(20),
    )
}
