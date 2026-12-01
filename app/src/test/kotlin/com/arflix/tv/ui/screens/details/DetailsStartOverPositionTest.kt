package com.arflix.tv.ui.screens.details

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetailsStartOverPositionTest {
    @Test fun `start over overrides a saved episode or movie position`() {
        assertEquals(0L, playbackStartPositionMs(true, 980_000L))
        assertEquals(0L, playbackStartPositionMs(true, null))
    }

    @Test fun `normal source selection retains its resume point`() {
        assertEquals(980_000L, playbackStartPositionMs(false, 980_000L))
        assertNull(playbackStartPositionMs(false, null))
    }
}
