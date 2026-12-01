package com.arflix.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerStartOverPositionTest {
    @Test fun `explicit zero starts at beginning despite synced history`() {
        assertEquals(0L, selectInitialPlaybackPositionMs(0L, 1_200_000L, 900_000L))
    }

    @Test fun `null continues from furthest saved source`() {
        assertEquals(1_200_000L, selectInitialPlaybackPositionMs(null, 1_200_000L, 900_000L))
    }

    @Test fun `explicit nonzero position wins over synced history`() {
        assertEquals(10_000L, selectInitialPlaybackPositionMs(10_000L, 1_200_000L, 900_000L))
    }

    @Test fun `invalid negative position cannot produce negative seek`() {
        assertEquals(0L, selectInitialPlaybackPositionMs(-1L, 1_200_000L, 900_000L))
    }

    @Test fun `empty histories start at zero`() {
        assertEquals(0L, selectInitialPlaybackPositionMs(null, 0L, 0L))
    }
}
