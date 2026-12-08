package com.arflix.tv.youtube

import android.content.Context
import android.util.Log
import com.arflix.tv.di.RepositoryAccessEntryPoint
import com.arflix.tv.util.settingsDataStore
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Observe only the adult's category field. Never copy or expose their history,
 * subscriptions, playlists or other profile settings, and never write a child override. */
internal fun youtubeInheritedSponsorCategories(context: Context): Flow<Set<String>> {
    val app = context.applicationContext
    val profiles = EntryPointAccessors.fromApplication(app, RepositoryAccessEntryPoint::class.java)
        .profileRepository().profiles
    return combine(profiles, app.settingsDataStore.data) { allProfiles, prefs ->
        inheritedYoutubeSponsorCategories(allProfiles) { ownerId ->
            val raw = prefs[YoutubeCloudKeys.key(ownerId, YoutubeCloudField.SPONSOR_CATEGORIES)]
            if (raw == null) null else runCatching {
                decodeYoutubeLibrary(raw).sponsorCategories
            }.getOrElse {
                // Malformed saved policy is not a reason to invent a new selection.
                Log.w("ArvioInvidious", "Could not read inherited SponsorBlock categories")
                emptySet()
            }
        }
    }.distinctUntilChanged().catch {
        // SponsorBlock must never block video playback when local settings are unavailable.
        Log.w("ArvioInvidious", "Inherited SponsorBlock settings unavailable")
        emit(emptySet())
    }
}
