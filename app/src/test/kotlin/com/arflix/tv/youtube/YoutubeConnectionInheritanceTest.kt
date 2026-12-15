package com.arflix.tv.youtube

import com.arflix.tv.data.model.Profile
import org.junit.Assert.*
import org.junit.Test

class YoutubeConnectionInheritanceTest {
    private val a = Profile(id = "a", name = "Parent A", createdAt = 20L)
    private val b = Profile(id = "b", name = "Parent B", createdAt = 10L)
    private val child = Profile(id = "child", name = "Child", isKidsProfile = true, allowKidsYoutube = true)
    private val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    private fun df(owner: String, token: String = key) = YoutubeDeviceSelection(owner,
        directfinSelected = true, directfin = DirectfinYoutubeConnection("https://df.example.net", token))
    private fun standalone(owner: String) = YoutubeDeviceSelection(owner, "https://iv.example.net")
    private fun select(active: Profile, profiles: List<Profile> = listOf(a, b, child),
                       entries: Map<String, YoutubeDeviceSelection>): YoutubeDeviceSelection =
        resolveYoutubeDeviceSelection(active.id, youtubeConnectionOwners(active.id, profiles)) { id ->
            entries[id] ?: YoutubeDeviceSelection(id)
        }

    @Test fun childUsesFirstConfiguredAdultInPersistedOrderNotCreationOrder() {
        val first = df(a.id)
        val result = select(child, entries = mapOf(a.id to first, b.id to standalone(b.id)))
        assertEquals(child.id, result.profileId)
        assertEquals(a.id, result.ownerProfileId)
        assertTrue(result.inherited)
        assertSame(first.directfin, result.directfin)
        assertFalse(result.canUseDirectfinAccount)
        val reordered = select(child, listOf(b, a, child), mapOf(a.id to first, b.id to standalone(b.id)))
        assertEquals(b.id, reordered.ownerProfileId)
        assertFalse(reordered.directfinSelected)
    }

    @Test fun disabledOrUnreadableParentUsesNextConfiguredAdultNotStaleStandalone() {
        val unreadable = YoutubeDeviceSelection(a.id, "https://old.example.net", directfinSelected = true)
        val result = select(child, entries = mapOf(a.id to unreadable, b.id to standalone(b.id)))
        assertEquals(b.id, result.ownerProfileId)
        assertEquals("https://iv.example.net", result.baseUrl)
        assertFalse(result.canUseDirectfinAccount)
        assertTrue(select(child, entries = mapOf(a.id to unreadable)).baseUrl.isEmpty())
    }

    @Test fun disabledChildAndMissingParentFailClosedEvenWithChildCredential() {
        val forbidden = child.copy(allowKidsYoutube = false)
        val result = select(forbidden, listOf(a, forbidden), mapOf(a.id to df(a.id), child.id to df(child.id)))
        assertTrue(result.baseUrl.isEmpty())
        assertNull(result.ownerProfileId)
        assertFalse(result.canUseDirectfinAccount)
        val noParent = select(child, listOf(child), mapOf(child.id to df(child.id)))
        assertTrue(noParent.baseUrl.isEmpty())
        assertNull(noParent.ownerProfileId)
        assertFalse(noParent.canUseDirectfinAccount)
    }

    @Test fun adultsNeverInheritAndOnlyOwnDirectfinCanUseAccountApi() {
        val result = select(a, entries = mapOf(b.id to df(b.id)))
        assertEquals(a.id, result.ownerProfileId)
        assertTrue(result.baseUrl.isEmpty())
        assertFalse(result.inherited)
        assertFalse(result.canUseDirectfinAccount)
        assertTrue(select(a, entries = mapOf(a.id to df(a.id))).canUseDirectfinAccount)
    }

    @Test fun changedOwnerOrKeyInvalidatesSelectionButEquivalentCredentialDoesNot() {
        val original = select(child, entries = mapOf(a.id to df(a.id)))
        val same = select(child, entries = mapOf(a.id to df(a.id)))
        val changedKey = select(child, entries = mapOf(a.id to df(a.id, "dfiv." + "a".repeat(32) + "." + "c".repeat(64))))
        val changedOwner = select(child, entries = mapOf(b.id to df(b.id)))
        assertTrue(sameYoutubeDeviceSelection(original, same))
        assertFalse(sameYoutubeDeviceSelection(original, changedKey))
        assertFalse(sameYoutubeDeviceSelection(original, changedOwner))
        assertFalse(changedOwner.canUseDirectfinAccount)
    }
}
