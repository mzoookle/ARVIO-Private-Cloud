package com.arflix.tv.ui.screens.search

import com.arflix.tv.data.model.KidsAgeLevel
import com.arflix.tv.data.model.Profile
import com.arflix.tv.youtube.DirectfinYoutubeConnection
import com.arflix.tv.youtube.InvidiousYoutubeProvider
import com.arflix.tv.youtube.YoutubeVideo
import org.junit.Assert.*
import org.junit.Test

class DirectfinGlobalSearchRoutingTest {
    private val origin = "https://youtube.example.net"
    private val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    private val adult = Profile(id = "adult", name = "Adult")
    private fun provider(apiKey: String = key) = InvidiousYoutubeProvider(DirectfinYoutubeConnection(origin, apiKey))

    @Test fun directfinUsesTheAuthenticatedProviderAndExistingDistributionGate() {
        val provider = provider()
        val route = searchYoutubeRoute(adult, null, origin, true, provider)
        assertSame(provider, route.directfinProvider)
        assertEquals(origin, route.origin)
        assertFalse(route.directfinPending)
        assertTrue(route.canSearchYoutube(false, true))
        assertTrue(route.canEnterYoutubeOnly(false, true))
        assertTrue(route.showYoutubeCategory(false, true))
        assertFalse(route.canSearchYoutube(true, false))
        assertFalse(route.canEnterYoutubeOnly(true, false))
        assertFalse(route.toString().contains(key))
    }

    @Test fun missingCredentialDoesNotFallBackEvenWithStandaloneOrigin() {
        val route = searchYoutubeRoute(adult, null, origin, true)
        assertTrue(route.directfinPending)
        assertNull(route.origin)
        assertNull(route.directfinProvider)
        assertFalse(route.canSearchYoutube(true, true))
        assertFalse(route.canEnterYoutubeOnly(true, true))
    }

    @Test fun changedCredentialsAndProfilesInvalidateResults() {
        val provider = provider()
        val first = searchYoutubeRoute(adult, null, origin, true, provider)
        assertEquals(first, searchYoutubeRoute(adult, null, origin, true, provider))
        assertNotEquals(first, searchYoutubeRoute(adult, null, origin, true, provider(key.dropLast(1) + "c")))
        assertNotEquals(first, searchYoutubeRoute(adult.copy(id = "other"), null, origin, true, provider))
        assertNotEquals(first, searchYoutubeRoute(adult, null, origin))
    }

    @Test fun kidsKeepLegacyAgeFilteredRouteDuringPolicyTransition() {
        val route = searchYoutubeRoute(adult, KidsAgeLevel.TEENS, origin, true, provider())
        assertNull(route.origin)
        assertNull(route.directfinProvider)
        assertFalse(route.canSearchYoutube(false, true))
        assertTrue(route.canSearchYoutube(true, true))
        val child = Profile(id = "child", name = "Child", isKidsProfile = true,
            kidsAgeLevel = KidsAgeLevel.LITTLE_KIDS.name, allowKidsYoutube = true)
        val childRoute = searchYoutubeRoute(child, null, origin, true, provider())
        assertNull(childRoute.directfinProvider)
        assertNull(childRoute.origin)
    }

    @Test fun authenticatedCardsNeverExposeAnArtworkUrl() {
        val video = YoutubeVideo("abcdefghijk", "Example", "Channel", 60, false)
        val card = invidiousSearchCards(provider(), listOf(video, video), authenticatedArtwork = true).single()
        assertTrue(card.isInvidiousSearchVideo())
        assertEquals(video.id, card.addonNativeId)
        assertEquals("", card.image)
        assertEquals("", card.backdrop)
    }
}
