package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubePlaylistsTest {
    private val id = "IVPLdf" + "a".repeat(32)
    private val entry = "b".repeat(32)
    private val other = "c".repeat(32)
    @Test fun stableEntriesAndLocalMusicFiltering() {
        val rows = parseDirectfinPlaylists("""[{"playlistId":"$id","title":"Example","videos":[{"indexId":"$entry","videoId":"abcdefghijk","title":"Remote"},{"indexId":"$other","videoId":"abcdefghijk","title":"Repeated"},{"indexId":"${"d".repeat(32)}","videoId":"df12345678B","title":"Music"}]}]""")
        assertTrue(rows.single().hasHiddenEntries)
        assertEquals(listOf(entry, other), rows.single().entries.map { it.id })
        assertEquals(listOf("abcdefghijk", "abcdefghijk"), rows.single().entries.map { it.video.id })
    }
    @Test fun rejectsDuplicateAndMalformedIds() {
        assertTrue(runCatching { parseDirectfinPlaylists("""[{"playlistId":"$id","title":"Example","videos":[{"indexId":"$entry","videoId":"abcdefghijk","title":"Remote"},{"indexId":"$entry","videoId":"abcdefghijk","title":"Repeated"}]}]""") }.isFailure)
        assertTrue(runCatching { parseDirectfinPlaylists("""[{"playlistId":"bad","title":"Example","videos":[]}]""") }.isFailure)
        assertTrue(runCatching { directfinPlaylistVideoBody("df12345678B") }.isFailure)
    }
    @Test fun movesStableEntryIdsAndRejectsInvalidOrder() {
        val ids = listOf(entry, other)
        assertEquals(listOf(other, entry), moveDirectfinPlaylistEntry(ids, other, -1))
        assertNull(moveDirectfinPlaylistEntry(ids, entry, -1))
        assertNull(moveDirectfinPlaylistEntry(ids, other, 1))
        assertNull(moveDirectfinPlaylistEntry(ids, "unknown", 1))
        assertTrue(runCatching { directfinPlaylistOrderBody(ids, listOf(entry, entry)) }.isFailure)
    }
    @Test fun requestUsesOriginSessionAndEntryId() {
        val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
        val c = DirectfinYoutubeConnection("https://youtube.example.net", key)
        val remove = c.playlistRequest("DELETE", id, entry, "sid")
        assertEquals("https://youtube.example.net/api/v1/auth/playlists/$id/videos/$entry", remove.url.toString())
        assertEquals(key, remove.header("X-Directfin-API-Key"))
        assertEquals("SID=sid", remove.header("Cookie"))
        val delete = c.playlistRequest("DELETE", id, null, "sid")
        assertEquals("https://youtube.example.net/api/v1/auth/playlists/$id?remote_only=true", delete.url.toString())
        val order = directfinPlaylistOrderBody(listOf(entry, other), listOf(other, entry))
        val reorder = c.playlistRequest("PUT", id, null, "sid", order)
        assertEquals("https://youtube.example.net/api/v1/auth/playlists/$id/videos?remote_only=true", reorder.url.toString())
        assertEquals(key, reorder.header("X-Directfin-API-Key"))
        assertEquals("SID=sid", reorder.header("Cookie"))
        assertTrue(runCatching { c.playlistRequest("DELETE", id, "abcdefghijk", "sid") }.isFailure)
        assertTrue(runCatching { c.playlistRequest("GET", null, null, "sid; bad=1") }.isFailure)
    }
}
