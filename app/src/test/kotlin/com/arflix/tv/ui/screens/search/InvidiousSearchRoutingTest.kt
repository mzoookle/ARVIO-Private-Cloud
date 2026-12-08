package com.arflix.tv.ui.screens.search

import com.arflix.tv.data.model.KidsAgeLevel
import com.arflix.tv.data.model.Profile
import com.arflix.tv.youtube.InvidiousYoutubeProvider
import com.arflix.tv.youtube.YoutubeVideo
import org.junit.Assert.*
import org.junit.Test

class InvidiousSearchRoutingTest {
    private val origin = "https://video.example.net"
    private val adult = Profile(id = "adult", name = "Adult")

    @Test fun configuredAdultUsesInvidious() {
        assertEquals(SearchYoutubeRoute("adult", null, origin), searchYoutubeRoute(adult, null, "$origin/"))
    }

    @Test fun missingOrInvalidOriginUsesLegacyRoute() {
        assertNull(searchYoutubeRoute(adult, null, "").origin)
        assertNull(searchYoutubeRoute(adult, null, "$origin/api").origin)
        assertNull(searchYoutubeRoute(null, null, origin).origin)
    }

    @Test fun kidsKeepTheirAgeFilteredRouteEvenWithYoutubeOptIn() {
        val child = Profile(id = "child", name = "Child", isKidsProfile = true,
            kidsAgeLevel = KidsAgeLevel.LITTLE_KIDS.name, allowKidsYoutube = true)
        assertEquals(SearchYoutubeRoute("child", KidsAgeLevel.LITTLE_KIDS, null), searchYoutubeRoute(child, null, origin))
        assertNull(searchYoutubeRoute(adult, KidsAgeLevel.TEENS, origin).origin)
    }

    @Test fun categoryVisibilityDoesNotDependOnConfiguredOrigin() {
        val configured = searchYoutubeRoute(adult, null, origin)
        val unconfigured = searchYoutubeRoute(adult, null, "")
        assertTrue(configured.showYoutubeCategory(true, true))
        assertTrue(unconfigured.showYoutubeCategory(true, true))
        assertFalse(configured.showYoutubeCategory(false, false))
        val noProfile = searchYoutubeRoute(null, null, origin)
        assertTrue(noProfile.showYoutubeCategory(true, true))
        assertFalse(noProfile.canEnterYoutubeOnly(true, true))
        assertFalse(noProfile.showYoutubeCategory(false, false))
        assertTrue(configured.canEnterYoutubeOnly(true, true))
        assertFalse(unconfigured.canEnterYoutubeOnly(true, true))
    }

    @Test fun kidsCategoryUsesAgeFilteredRouteOnly() {
        val child = Profile(id = "child", name = "Child", isKidsProfile = true,
            kidsAgeLevel = KidsAgeLevel.LITTLE_KIDS.name, allowKidsYoutube = true)
        val route = searchYoutubeRoute(child, null, origin)
        assertTrue(route.showYoutubeCategory(true, true))
        assertTrue(route.canEnterYoutubeOnly(true, true))
        assertNull(route.origin)
        assertFalse(route.copy(origin = origin).canEnterYoutubeOnly(true, true))
        assertFalse(route.canEnterYoutubeOnly(false, false))
    }

    @Test fun privatePlayBuildUsesOnlyConfiguredInvidious() {
        val configured = searchYoutubeRoute(adult, null, origin)
        val unconfigured = searchYoutubeRoute(adult, null, "")
        assertTrue(configured.showYoutubeCategory(false, true))
        assertTrue(configured.canEnterYoutubeOnly(false, true))
        assertTrue(configured.canSearchYoutube(false, true))
        assertTrue(unconfigured.showYoutubeCategory(false, true))
        assertFalse(unconfigured.canEnterYoutubeOnly(false, true))
        assertFalse(unconfigured.canSearchYoutube(false, true))
        assertFalse(configured.canSearchYoutube(true, false))
        assertFalse(configured.canSearchYoutube(false, false))
        assertTrue(unconfigured.canSearchYoutube(true, true))
    }

    @Test fun invidiousOptInCannotEnableLegacyKidsSearch() {
        val child = Profile(id = "child", name = "Child", isKidsProfile = true,
            kidsAgeLevel = KidsAgeLevel.LITTLE_KIDS.name, allowKidsYoutube = true)
        val route = searchYoutubeRoute(child, null, origin)
        assertFalse(route.showYoutubeCategory(false, true))
        assertFalse(route.canEnterYoutubeOnly(false, true))
        assertFalse(route.canSearchYoutube(false, true))
        assertTrue(route.canSearchYoutube(true, true))
        assertFalse(route.copy(origin = origin).canSearchYoutube(true, true))
        assertFalse(searchYoutubeRoute(adult, KidsAgeLevel.TEENS, origin).canSearchYoutube(false, true))
        assertFalse(SearchYoutubeRoute(null, null, origin).canSearchYoutube(false, true))
    }

    @Test fun routesDifferByProfileOriginAndAgePolicy() {
        val first = searchYoutubeRoute(adult, null, origin)
        assertNotEquals(first, searchYoutubeRoute(adult.copy(id = "other"), null, origin))
        assertNotEquals(first, searchYoutubeRoute(adult, null, "https://other.example.net"))
        assertNotEquals(first, searchYoutubeRoute(adult, KidsAgeLevel.TEENS, origin))
    }

    @Test fun cardsCarryExactVideoIdAndInvidiousArtworkWithoutLegacyRegistration() {
        val video = YoutubeVideo("abcdefghijk", "Example video", "Example channel", 3723, false)
        val provider = InvidiousYoutubeProvider(origin)
        val card = invidiousSearchCards(provider, listOf(video, video)).single()
        assertTrue(card.isInvidiousSearchVideo())
        assertTrue(card.isYouTubeVideo())
        assertFalse(card.isYouTubeSearchAction())
        assertEquals(video.id, card.addonNativeId)
        assertEquals("$origin/vi/${video.id}/mqdefault.jpg", card.image)
        assertEquals(card.image, card.backdrop)
        assertEquals("Example channel · 1:02:03", card.subtitle)
    }

    @Test fun liveVideoRemainsPlayableAndMarkedLive() {
        val video = YoutubeVideo("abcdefghijk", "Live video", "Channel", null, true)
        val card = invidiousSearchCards(InvidiousYoutubeProvider(origin), listOf(video)).single()
        assertEquals("Channel · LIVE", card.subtitle)
        assertEquals(video.id, card.addonNativeId)
    }
}
