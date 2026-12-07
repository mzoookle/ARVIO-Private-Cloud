package com.arflix.tv.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Process-wide navigation state. Kids profiles may show Live TV when permitted,
 * while Music and News remain adults-only.
 */
object KidsNavigation {
    /** Set by the navigation host from the active profile. */
    /** True for every kids profile, even when Live TV is permitted. */
    var isKidsProfile by mutableStateOf(false)
    /** True when Live TV is blocked for the current kids profile. */
    var hideLiveTv by mutableStateOf(false)
    /** Fail closed until the navigation host has an active profile. */
    var hideYoutube by mutableStateOf(true)
}
