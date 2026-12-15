# ARVIO Directfin YouTube Web — Phase 5a

This is the isolated browser transport and connectivity increment. It adds a temporary diagnostic page at `/directfin-youtube-test` and a reusable transport. It does not change the existing YouTube UI, saved profile settings, local/Cloud library, global search or playback. Remove the diagnostic page once integrated settings replace it. Use only on a trusted development/test deployment of ARVIO.

## Test

From the repository root apply the patch, then run `cd web`, `npm test` and `npm run build` (with the normal project dependencies installed). Start the Web app using your normal development command (`npm run dev` if appropriate). Open `/directfin-youtube-test` at that Web origin. Enter the **HTTPS origin of the Directfin Invidious-compatible API listener**, not the Directfin Web UI or upstream Invidious instance. Paste a personal Directfin API key. Test connection, search for a regular remote video, and click Inspect. The result reports how many progressive/adaptive URLs match the signed-grant contract and whether an authenticated thumbnail was retrieved. A count of zero for either format can be legitimate for individual videos; try a known normal video. This is metadata validation, not media playback or cryptographic verification of grants. The page does not display grant URLs. Disconnect clears the in-memory connection, cancels requests and revokes the thumbnail object URL.

## Browser boundary

All requests go directly to the configured HTTPS listener using `X-Directfin-API-Key` for authenticated metadata/artwork. No generic URL proxy, cookies, external redirects, persistent key storage, cloud sync or public upstream fallback. Directfin's existing permissions remain authoritative. The browser must be able to resolve and reach the listener and trust its TLS certificate. If ARVIO and the listener have different origins, a reverse proxy or server CORS policy must permit the exact ARVIO origin (including port), OPTIONS preflight, GET and `X-Directfin-API-Key` (and Accept if requested). Preflight must be answered without a personal key; actual GET requests still require Directfin authentication. Avoid wildcard access and avoid forwarding API keys upstream or logging them. Keep existing admin/auth protections. If a Content-Security-Policy is enforced, `connect-src` must allow the listener and `img-src` must allow `blob:` for the authenticated thumbnail. This patch does not change Directfin, Pomerium or CSP. Media range/CORS, redirect safety and playback are later work.

The key is memory-only during this increment; browser scripts/extensions on a trusted origin can access browser credentials. Do not enter the key on an untrusted ARVIO deployment. Do not share network dumps with keys or signed grant queries.

## Next increments

5b: profile-scoped backend selection and connection settings, authenticated provider/thumbnail integration, dedicated tab and global search. Decide persistence and Kids inheritance explicitly; no key in Private Cloud.

5c: native browser playback using signed Directfin grants, progressive first then adaptive, quality, resume, captions and SponsorBlock; no reusable key on media requests. Verify actual server manifest/media contracts before using them.

5d: account history, resume, subscriptions/feed, playlists and Watch Later, with no local fallback on a remote account failure.

5e: UI parity with validated Android: YouTube after TV, Music-style pills, one settings gear, Details only on search cards, horizontal collection controls, list views with side-by-side actions and accessible scrollable descriptions. Test desktop/touch/TV, both backends and Kids restrictions.
