package com.arflix.tv.ui.screens.search

import com.arflix.tv.data.model.KidsAgeLevel
import com.arflix.tv.data.model.MediaItem
import com.arflix.tv.data.model.Profile
import com.arflix.tv.youtube.YoutubeProvider
import com.arflix.tv.youtube.YoutubeVideo
import com.arflix.tv.youtube.normalizeYoutubeOrigin

/** Results belong to one profile, age policy and configured provider. */
data class SearchYoutubeRoute(
    val profileId: String?, val kidsLevel: KidsAgeLevel?, val origin: String?,
    val directfinPending: Boolean = false,
    // Identity of the authenticated provider invalidates results on credential changes.
    internal val directfinProvider: YoutubeProvider? = null,
)

/** The two providers have independent distribution gates; never enable legacy via Invidious. */
internal fun SearchYoutubeRoute.canSearchYoutube(legacyAvailable: Boolean, invidiousAvailable: Boolean): Boolean =
    if (directfinPending) false else if (origin != null) invidiousAvailable && profileId != null && kidsLevel == null
    else legacyAvailable

/** Show the category before the account-wide origin has loaded; kids only use the legacy corpus. */
internal fun SearchYoutubeRoute.showYoutubeCategory(legacyAvailable: Boolean, invidiousAvailable: Boolean): Boolean =
    if (directfinPending) false else if (kidsLevel != null) legacyAvailable else invidiousAvailable

/** Adults require configured Invidious; kids require the existing, age-filtered route. */
internal fun SearchYoutubeRoute.canEnterYoutubeOnly(legacyAvailable: Boolean, invidiousAvailable: Boolean): Boolean =
    !directfinPending && profileId != null && if (kidsLevel != null) origin == null && legacyAvailable
    else origin != null && invidiousAvailable

internal fun searchYoutubeRoute(profile: Profile?, activeKidsLevel: KidsAgeLevel?, configuredOrigin: String, directfinSelected: Boolean = false,
    directfinProvider: YoutubeProvider? = null): SearchYoutubeRoute {
    // The unrestricted Invidious API must never replace YouTube Kids search.
    // Treat either source of age policy as restrictive during a profile transition.
    val kidsLevel = profile?.kidsLevel ?: activeKidsLevel
    val adult = profile != null && !profile.isKidsProfile && kidsLevel == null
    val origin = if (adult && (!directfinSelected || directfinProvider != null)) {
        normalizeYoutubeOrigin(configuredOrigin)
    } else null
    val authenticated = directfinProvider.takeIf { directfinSelected && adult && origin != null }
    val directfinPending = directfinSelected && kidsLevel == null && authenticated == null
    return SearchYoutubeRoute(profile?.id, kidsLevel, origin, directfinPending, authenticated)
}

private const val INVIDIOUS_SEARCH_ADDON_ID = "arvio_invidious_search"

internal fun MediaItem.isInvidiousSearchVideo(): Boolean = addonNativeAddonId == INVIDIOUS_SEARCH_ADDON_ID

/** Display-only cards. They are not registered as upstream native addon movies. */
internal fun invidiousSearchCards(provider: YoutubeProvider, videos: List<YoutubeVideo>, authenticatedArtwork: Boolean = false): List<MediaItem> =
    videos.distinctBy { it.id }.take(30).mapIndexed { index, video ->
        val duration = if (video.live) "LIVE" else video.durationSeconds?.let { seconds ->
            if (seconds >= 3600) "%d:%02d:%02d".format(java.util.Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
            else "%d:%02d".format(java.util.Locale.ROOT, seconds / 60, seconds % 60)
        }
        // Directfin artwork is fetched separately with origin-bound authentication.
        val artwork = if (authenticatedArtwork) "" else provider.thumbnail(video)
        MediaItem(
            id = Int.MIN_VALUE + 1 + index,
            title = video.title,
            subtitle = listOfNotNull(video.author.takeIf { it.isNotBlank() }, duration).joinToString(" · "),
            image = artwork,
            backdrop = artwork,
            addonNativeAddonId = INVIDIOUS_SEARCH_ADDON_ID,
            addonNativeId = video.id,
            showPlaybackProgress = false,
        )
    }
