package com.arflix.tv.youtube

import com.arflix.tv.BuildConfig

/** Missing is the only state that uses the deployment default; empty is an explicit disable. */
internal fun effectiveYoutubeOrigin(saved: String?): String =
    if (saved != null) YoutubeInstanceCloud.validated(saved).orEmpty()
    else normalizeYoutubeOrigin(BuildConfig.YOUTUBE_DEFAULT_INVIDIOUS_URL).orEmpty()

internal fun effectiveSponsorOrigin(saved: String?): String =
    if (saved != null) YoutubeSponsorCloud.validated(saved).orEmpty()
    else normalizeSponsorOrigin(BuildConfig.YOUTUBE_DEFAULT_SPONSORBLOCK_URL).orEmpty()
