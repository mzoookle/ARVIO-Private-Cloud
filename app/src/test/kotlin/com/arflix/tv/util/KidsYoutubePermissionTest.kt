package com.arflix.tv.util

import com.arflix.tv.data.model.Profile
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class KidsYoutubePermissionTest {
    @Test fun `legacy kids profiles default to off and adults retain access`() {
        assertTrue(Profile(name = "Adult").canOpenYoutube)
        assertFalse(Profile(name = "Child", isKidsProfile = true).canOpenYoutube)
        val old = Gson().fromJson("""{"name":"Child","isKidsProfile":true}""", Profile::class.java)
        assertNull(old.allowKidsYoutube)
        assertFalse(old.canOpenYoutube)
    }

    @Test fun `youtube and live tv permissions are independent`() {
        val child = Profile(name = "Child", isKidsProfile = true, allowKidsYoutube = true)
        assertTrue(child.canOpenYoutube)
        assertFalse(child.canOpenLiveTv)
        val iptvOnly = child.copy(allowKidsYoutube = false, allowKidsLiveTv = true)
        assertFalse(iptvOnly.canOpenYoutube)
        assertTrue(iptvOnly.canOpenLiveTv)
    }

    @Test fun `permission round trips with the profile and explicit revocation survives`() {
        val gson = Gson()
        val child = Profile(name = "Child", isKidsProfile = true, allowKidsYoutube = true)
        for (allowed in listOf(true, false)) {
            val restored = gson.fromJson(gson.toJson(child.copy(allowKidsYoutube = allowed)), Profile::class.java)
            assertEquals(allowed, restored.canOpenYoutube)
        }
    }
}
