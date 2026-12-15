# Phase 3a.1: Directfin YouTube history

Adult-owned Directfin connections use the account history API. A playback-only
provider (including inherited kids connections) has no account client. Kids and
standalone Invidious continue to use the existing local/profile cloud library.
Existing local history is not imported or changed by adult Directfin playback.

Directfin uses POST /login?type=invidious (form email=directfin, password=API key),
then GET /api/v1/auth/history and POST/DELETE /api/v1/auth/history/:id with
X-Directfin-API-Key and a scoped SID. Redirects are disabled; SID is memory-only.
One explicit 401 triggers reauthentication. History lists are ordered IDs, not
positions. Phase 3a.2 must extend the API for resume; until then adult Directfin
playback starts at zero and does not modify the standalone resume library.

History is refreshed when opened, after closing playback, after mutations, or
manually. Metadata is hydrated in groups of 25 with at most four concurrent
requests. Unavailable entries remain removable. Mutations are serialized per
provider. No automatic upload, no offline replay, and no periodic remote writes.
Clear iterates the remote video IDs from the server snapshot (including beyond
the visible page), excluding Directfin's reserved local music IDs. Partial
clear failures are reported and history is refreshed. Other clients can add
entries during clear; it is not an atomic account-wide clear.

No server changes are needed. Test on both Android flavors and against the
same Directfin account in Videre and Directfin Web. Confirm children never
call /login or /api/v1/auth/history and that no keys or SID values appear in
logs. Existing parent API key inheritance is a client-side access boundary.
