package com.arflix.tv.youtube

import com.arflix.tv.ui.screens.search.SearchYoutubeRoute
import com.arflix.tv.ui.screens.search.canSearchYoutube
import com.arflix.tv.ui.screens.search.canEnterYoutubeOnly
import com.arflix.tv.ui.screens.search.showYoutubeCategory
import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubeDeviceSelectionTest {
    private val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    private val origin = "https://youtube.example.net"
    @Test fun selectionDoesNotFallbackWhenCredentialIsUnavailable() {
        val standalone = "http://invidious.example.net"
        assertEquals(standalone, YoutubeDeviceSelection("p", standalone).baseUrl)
        assertEquals("", YoutubeDeviceSelection("p", standalone, true).baseUrl)
        val connection = DirectfinYoutubeConnection(origin, key)
        assertEquals(origin, YoutubeDeviceSelection("p", standalone, true, connection).baseUrl)
        assertFalse(connection.toString().contains(key))
    }
    @Test fun savedCredentialComparisonBindsExactOriginAndKey() {
        val first = DirectfinYoutubeConnection(origin, key)
        assertTrue(first.sameCredential(DirectfinYoutubeConnection(origin + "/", key)))
        assertFalse(first.sameCredential(DirectfinYoutubeConnection("https://other.example.net", key)))
        assertFalse(first.sameCredential(DirectfinYoutubeConnection(origin, key.dropLast(1) + "c")))
    }
    @Test fun connectionTestRequiresDirectfinMarker() {
        assertTrue(isDirectfinStats("""{"software":{"name":"invidious","branch":"directfin"}}"""))
        assertFalse(isDirectfinStats("""{"software":{"name":"invidious","branch":"master"}}"""))
        assertFalse(isDirectfinStats("{}"))
        assertFalse(isDirectfinStats("<html>Login</html>"))
    }
    @Test fun globalSearchDoesNotSendUnauthenticatedRequestsOrFallbackInDirectfinMode() {
        val route = SearchYoutubeRoute("p", null, null, directfinPending = true)
        assertFalse(route.canSearchYoutube(true, true))
        assertFalse(route.canEnterYoutubeOnly(true, true))
        assertFalse(route.showYoutubeCategory(true, true))
    }
}
