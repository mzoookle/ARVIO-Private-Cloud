package com.arflix.tv.youtube

import com.arflix.tv.data.model.Profile

/** Persisted profile order is the policy. A child never contributes its own credentials. */
internal fun youtubeConnectionOwners(activeId: String?, profiles: List<Profile>): List<String> {
    val active = profiles.firstOrNull { it.id == activeId } ?: return emptyList()
    if (!active.canOpenYoutube) return emptyList()
    return if (active.isKidsProfile) profiles.filterNot { it.isKidsProfile }.map { it.id }.distinct()
    else listOf(active.id)
}

/** Adults retain their own incomplete selection for setup; kids only inherit a usable connection. */
internal fun resolveYoutubeDeviceSelection(
    activeId: String?, owners: List<String>, read: (String) -> YoutubeDeviceSelection,
): YoutubeDeviceSelection {
    if (activeId != null) for (ownerId in owners) {
        val candidate = read(ownerId)
        if (ownerId == activeId || (!candidate.loading && candidate.baseUrl.isNotBlank())) {
            return candidate.copy(profileId = activeId, ownerProfileId = ownerId)
        }
    }
    return YoutubeDeviceSelection(activeId, ownerProfileId = null)
}

/** Keep the current provider identity when unrelated household settings change. */
internal fun sameYoutubeDeviceSelection(a: YoutubeDeviceSelection, b: YoutubeDeviceSelection): Boolean =
    a.profileId == b.profileId && a.ownerProfileId == b.ownerProfileId &&
        a.invidiousOrigin == b.invidiousOrigin && a.directfinSelected == b.directfinSelected &&
        a.loading == b.loading && when {
            a.directfin == null -> b.directfin == null
            b.directfin == null -> false
            else -> a.directfin.sameCredential(b.directfin)
        }
