package com.arflix.tv.youtube

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class YoutubeProviderTest {
    private val video = """{"type":"video","videoId":"aBc123_-XyZ","title":"Example","author":"Channel","lengthSeconds":125,"liveNow":false}"""

    @Test fun normalizesOnlyExplicitOrigins() {
        assertEquals("https://example.net", normalizeYoutubeOrigin("HTTPS://EXAMPLE.NET/"))
        assertEquals("http://192.168.1.5:3000", normalizeYoutubeOrigin("http://192.168.1.5:3000"))
        listOf("example.net", "file:///etc/passwd", "https://user:pass@host", "https://@host", "https://host/path", "https://host/a/..", "https://host?", "https://host#", "https:///host", "https://host\\foo").forEach { assertNull(it, normalizeYoutubeOrigin(it)) }
    }

    @Test fun filtersInvalidAndDuplicateResults() {
        val result = parseYoutubeSearch("[$video,$video,null,{\"type\":\"playlist\",\"videoId\":\"12345678901\"}]")
        assertEquals(1, result.size)
        assertEquals(125, result.single().durationSeconds)
        assertEquals("Example", result.single().title)
    }

    @Test fun searchUsesConfiguredInstanceAndEscapesQuery() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("[$video]"))
            val base = server.url("/").toString().trimEnd('/')
            val source = InvidiousYoutubeProvider(base)
            val found = source.search(" Linux & Go #1 ", 2).single()
            val request = server.takeRequest()
            assertEquals("/api/v1/search", request.requestUrl?.encodedPath)
            assertEquals("Linux & Go #1", request.requestUrl?.queryParameter("q"))
            assertEquals("video", request.requestUrl?.queryParameter("type"))
            assertEquals("2", request.requestUrl?.queryParameter("page"))
            assertNull(request.getHeader("Authorization"))
            assertEquals("$base/watch?v=${found.id}", source.watchUrl(found))
            assertEquals("$base/vi/${found.id}/mqdefault.jpg", source.thumbnail(found))
        }
    }

    @Test fun redirectsAndHttpErrorsAreNotEmptySuccesses() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.net/login"))
            server.enqueue(MockResponse().setResponseCode(503))
            val source = InvidiousYoutubeProvider(server.url("/").toString())
            listOf(302, 503).forEach { code ->
                val error = runCatching { source.search("example") }.exceptionOrNull()
                assertTrue(error is IOException)
                assertTrue(error?.message.orEmpty().contains(code.toString()))
            }
            assertEquals(2, server.requestCount)
        }
    }
    @Test fun channelVideosUsesContinuationAndNoAuth() = runBlocking {
        MockWebServer().use { server ->
            val channel = "UC" + "a".repeat(22)
            server.enqueue(MockResponse().setBody("""{"videos":[$video],"continuation":"next+token"}"""))
            val provider = InvidiousYoutubeProvider(server.url("/").toString())
            val page = provider.channelVideos(channel, "prev&token")
            assertEquals("next+token", page.continuation)
            assertEquals("Example", page.videos.single().title)
            val request = server.takeRequest()
            assertEquals("/api/v1/channels/$channel/videos", request.requestUrl?.encodedPath)
            assertEquals("prev&token", request.requestUrl?.queryParameter("continuation"))
            assertNull(request.getHeader("Authorization"))
        }
    }

    @Test fun videoDetailsAcceptsChannelIdAndPlainDescription() = runBlocking {
        MockWebServer().use { server ->
            val channel = "UC" + "a".repeat(22)
            val original = parseYoutubeSearch("[$video]").single()
            server.enqueue(MockResponse().setBody(video.dropLast(1) + """, "authorId":"$channel","description":"Plain text","descriptionHtml":"<script>ignored</script>"}"""))
            val provider = InvidiousYoutubeProvider(server.url("/").toString())
            val details = provider.details(original)
            assertEquals(channel, details.video.authorId)
            assertEquals("Plain text", details.description)
            val request = server.takeRequest()
            assertEquals("/api/v1/videos/${original.id}", request.requestUrl?.encodedPath)
            assertEquals("false", request.requestUrl?.queryParameter("local"))
            assertNull(request.getHeader("Authorization"))
        }
    }
}
