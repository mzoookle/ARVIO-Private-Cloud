package com.arflix.tv.youtube

import com.arflix.tv.data.model.Profile
import org.junit.Assert.*
import org.junit.Test

class YoutubeSponsorInheritanceTest {
    private val parent = Profile(id = "parent", name = "Parent", createdAt = 20L)
    private val child = Profile(id = "child", name = "Child", isKidsProfile = true, createdAt = 10L)
    private val adult = Profile(id = "adult", name = "Adult", createdAt = 30L)

    @Test fun inheritsOnlyPrimaryAdultsCategoriesRegardlessOfProfileOrder() {
        val requested = mutableListOf<String>()
        val categories = inheritedYoutubeSponsorCategories(listOf(child, adult, parent)) {
            requested += it
            setOf("sponsor", "selfpromo", "interaction", "music_offtopic", "unknown")
        }
        assertEquals(listOf(parent.id), requested)
        assertEquals(setOf("sponsor", "selfpromo", "interaction", "music_offtopic"), categories)
        assertEquals(parent, youtubeSponsorPolicyOwner(listOf(parent, child, adult)))
    }

    @Test fun explicitEmptySelectionIsNotReplacedByDefault() {
        assertEquals(emptySet<String>(), inheritedYoutubeSponsorCategories(listOf(parent, child)) { emptySet() })
    }

    @Test fun missingAdultSelectionUsesExistingDefault() {
        assertEquals(defaultYoutubeSponsorCategories, inheritedYoutubeSponsorCategories(listOf(parent, child)) { null })
    }

    @Test fun noAdultDoesNotReadAnyChildSettings() {
        assertEquals(defaultYoutubeSponsorCategories, inheritedYoutubeSponsorCategories(listOf(child)) {
            error("Child settings must not be read as the parent policy")
        })
    }

    @Test fun equalCreationDatesUseStableIdTieBreaker() {
        val first = parent.copy(id = "a")
        val second = parent.copy(id = "b")
        assertEquals(first, youtubeSponsorPolicyOwner(listOf(second, first, child)))
        assertEquals(first, youtubeSponsorPolicyOwner(listOf(first, second, child)))
    }

    @Test fun deletionUsesNextAdultWithoutCopyingPreviousPolicy() {
        assertEquals(setOf("intro"), inheritedYoutubeSponsorCategories(listOf(child, adult)) {
            assertEquals(adult.id, it)
            setOf("intro")
        })
    }
}
