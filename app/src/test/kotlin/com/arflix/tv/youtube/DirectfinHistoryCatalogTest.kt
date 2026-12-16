package com.arflix.tv.youtube

import okhttp3.FormBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectfinHistoryCatalogTest {
    private val connection = DirectfinYoutubeConnection(
        "https://directfin.example.invalid", "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    )
    private val id = "abcdefghijk"

    @Test fun videoHeaderIsLimitedToHistoryAndProgress() {
        val catalog = "X-Directfin-Catalog"
        listOf(
            connection.historyRequest("GET", null, 1, "sid"),
            connection.historyRequest("POST", id, null, "sid"),
            connection.historyRequest("DELETE", id, null, "sid"),
            connection.progressRequest("GET", id, "sid"),
            connection.progressRequest("POST", id, "sid"),
            connection.progressRequest("PUT", id, "sid", FormBody.Builder().build())
        ).forEach {
            assertEquals(listOf("video"), it.headers.values(catalog))
            assertEquals("SID=sid", it.header("Cookie"))
        }
        assertNull(connection.historyLoginRequest().header(catalog))
        assertNull(connection.subscriptionRequest("GET", null, true, "sid").header(catalog))
        assertNull(connection.watchLaterRequest("GET", null, "sid").header(catalog))
        assertNull(connection.thumbnailRequest(id).header(catalog))
    }
}
