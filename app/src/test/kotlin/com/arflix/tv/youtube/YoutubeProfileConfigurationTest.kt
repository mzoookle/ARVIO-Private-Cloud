package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeProfileConfigurationTest {
    @Test fun standaloneOverridesAreIndependentAndExplicitDisableWins() {
        val old = "https://old.example.net"
        assertEquals(old, profileYoutubeOrigin(null, old))
        assertEquals("https://a.example.net", profileYoutubeOrigin("https://a.example.net", old))
        assertEquals("", profileYoutubeOrigin("", old))
        assertEquals("", profileYoutubeOrigin("invalid", old))
        assertNotEquals(profileYoutubeOriginKey("a"), profileYoutubeOriginKey("b"))
    }

    @Test fun sponsorOverridesAreIndependentAndExplicitDisableWins() {
        val old = "https://sponsor.example.net"
        assertEquals(old, profileSponsorOrigin(null, old))
        assertEquals("https://a.example.net", profileSponsorOrigin("https://a.example.net", old))
        assertEquals("", profileSponsorOrigin("", old))
        assertEquals("", profileSponsorOrigin("invalid", old))
        assertNotEquals(profileYoutubeSponsorKey("a"), profileYoutubeSponsorKey("b"))
        assertNotEquals(profileYoutubeSponsorKey("a"), profileYoutubeOriginKey("a"))
    }
}
