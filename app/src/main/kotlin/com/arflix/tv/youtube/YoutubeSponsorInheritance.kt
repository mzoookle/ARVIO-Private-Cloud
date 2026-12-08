package com.arflix.tv.youtube

import com.arflix.tv.data.model.Profile

/** No parent profile ID exists in the profile model. Use the oldest adult as the
 * household policy owner, with an ID tie-breaker for identical creation dates. */
internal fun youtubeSponsorPolicyOwner(profiles: List<Profile>): Profile? =
    profiles.filterNot { it.isKidsProfile }
        .minWithOrNull(compareBy<Profile> { it.createdAt }.thenBy { it.id })

/** Null means no saved selection; an explicitly empty selection must remain empty. */
internal fun inheritedYoutubeSponsorCategories(
    profiles: List<Profile>,
    readCategories: (String) -> Set<String>?,
): Set<String> {
    val owner = youtubeSponsorPolicyOwner(profiles) ?: return defaultYoutubeSponsorCategories
    return readCategories(owner.id)?.let(::canonicalSponsorCategories) ?: defaultYoutubeSponsorCategories
}
