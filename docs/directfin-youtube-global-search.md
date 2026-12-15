# Directfin YouTube Android global search (Phase 2)

With an adult profile configured for Directfin, the existing YouTube search row and YouTube-only category use the same authenticated provider as the YouTube tab. Results open the existing native YouTube player and history flow. Thumbnails use the bounded, no-redirect Directfin image client; they do not put credentials or an upstream image URL into a MediaItem or shared image cache.

The existing distribution flags remain authoritative. Changing the profile, selected backend or saved credential invalidates the old route and results. While the device selection is restoring, or when a selected Directfin credential is unavailable, adult global YouTube search fails closed. Existing age-filtered kids search and standalone Invidious search retain their own routes. Directfin server-backed history, subscriptions and playlists remain future phases.

Validate the YouTube-only category and the on-demand row on mobile and TV, including voice input, thumbnails, native playback, D-pad focus restoration, invalid credentials, profile/backend transitions, and ordinary movie/TV/add-on search. Do not log API keys or signed stream URLs.
