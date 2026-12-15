package com.arflix.tv.youtube

import android.content.Context
import android.util.Log
import com.arflix.tv.util.settingsDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Child policy follows the selected connection owner, not a different household adult. */
internal fun youtubeSponsorCategoriesForOwner(context: Context, ownerId: String?): Flow<Set<String>> =
    context.applicationContext.settingsDataStore.data.map { prefs ->
        if (ownerId == null) return@map emptySet<String>()
        val raw = prefs[YoutubeCloudKeys.key(ownerId, YoutubeCloudField.SPONSOR_CATEGORIES)]
        if (raw == null) defaultYoutubeSponsorCategories else try {
            decodeYoutubeLibrary(raw).sponsorCategories?.let(::canonicalSponsorCategories)
                ?: defaultYoutubeSponsorCategories
        } catch (_: Exception) {
            Log.w("ArvioInvidious", "Could not read inherited SponsorBlock categories")
            emptySet()
        }
    }.distinctUntilChanged().catch {
        Log.w("ArvioInvidious", "Inherited SponsorBlock settings unavailable")
        emit(emptySet())
    }
