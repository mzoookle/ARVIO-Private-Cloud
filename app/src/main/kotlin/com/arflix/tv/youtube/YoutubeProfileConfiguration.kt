package com.arflix.tv.youtube

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.arflix.tv.util.settingsDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

// Profile overrides. The old account-wide Cloud fields remain read-only compatibility defaults.
// Missing override is different from an explicitly disabled (empty) value.
internal fun profileYoutubeOriginKey(id: String) = stringPreferencesKey("youtube_profile_origin_v1:$id")
internal fun profileYoutubeSponsorKey(id: String) = stringPreferencesKey("youtube_profile_sponsor_v1:$id")

internal fun profileYoutubeOrigin(profileValue: String?, legacy: String?): String =
    if (profileValue == null) effectiveYoutubeOrigin(legacy) else YoutubeInstanceCloud.validated(profileValue).orEmpty()

internal fun profileSponsorOrigin(profileValue: String?, legacyEffective: String): String =
    if (profileValue == null) legacyEffective else YoutubeSponsorCloud.validated(profileValue).orEmpty()

/** Phase 3a.0a retains the old household SponsorBlock policy for kids; 3a.0b selects their parent. */
internal fun profileYoutubeSponsorOrigin(context: Context, profileId: String?): Flow<String> {
    val app = context.applicationContext
    val legacy = youtubeSponsorOrigin(app)
    if (profileId == null) return legacy
    return combine(legacy, app.settingsDataStore.data) { origin, prefs ->
        profileSponsorOrigin(prefs[profileYoutubeSponsorKey(profileId)], origin)
    }.distinctUntilChanged()
}

internal suspend fun saveProfileYoutubeSponsorOrigin(context: Context, profileId: String, origin: String) {
    require(profileId.isNotBlank())
    val normalized = requireNotNull(YoutubeSponsorCloud.validated(origin))
    context.applicationContext.settingsDataStore.edit {
        it[profileYoutubeSponsorKey(profileId)] = normalized
        YoutubeSettingsSync.stamp(it, profileId, YoutubeSettingsSync.SPONSOR)
    }
    YoutubeSettingsSync.notify(context, profileId)
}
