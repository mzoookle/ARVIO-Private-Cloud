package com.arflix.tv.ui.screens.details

/** Preserve a distinct restart intent across source selection and player navigation. */
internal fun playbackStartPositionMs(restartFromBeginning: Boolean, resumePositionMs: Long?): Long? =
    if (restartFromBeginning) 0L else resumePositionMs
