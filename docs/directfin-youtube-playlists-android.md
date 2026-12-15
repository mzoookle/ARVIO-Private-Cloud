# Phase 3c.1: private playlists

Adult own-account Directfin providers use the existing SID and API key for playlist list/create/rename/add/remove. A repeated video is represented by its stable `indexId`, not deduplicated. Local music rows are hidden and never added or removed. Whole-playlist deletion is intentionally unavailable: the native endpoint can delete hidden local tracks. Reordering and dedicated Watch Later synchronization remain follow-up work. Watch Later explicitly remains ARVIO-managed; existing local named playlists are preserved, but hidden for Directfin adults. Kids and standalone profiles keep their existing library. No mutation is retried except a definite 401; refresh after ambiguous failures. No server migration required.

## Phase 3c.2

Apply the matching Directfin remote-only mutation guard first. Android always
sends `remote_only=true` for whole-playlist delete and reorder, never retries
without it, and uses stable entry IDs for an exact expected order and permutation.
Move-up/down controls operate on individual occurrences, including repeated videos.
The server rejects mixed local-music playlists even when hidden entries are not
visible to ARVIO. A stale reorder is rejected and the UI reloads the list. Old
servers reject these guarded requests; all existing operations remain unchanged.
Whole-playlist deletion requires confirmation. Kids and standalone profiles
remain on their existing local library paths.
