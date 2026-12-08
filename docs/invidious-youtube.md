# Self-hosted YouTube (Invidious)

ARVIO can browse YouTube through a user-configured Invidious instance. No Invidious account or vendor YouTube account is required for API browsing. ARVIO owns the personal library; it does not synchronize with a YouTube or Invidious account.

## Setup

1. Deploy Invidious and its supported Companion service following their upstream documentation.
2. Configure the Invidious **origin** (for example `https://invidious.example.net`, without credentials, paths, or query parameters) in ARVIO's YouTube settings as an adult profile.
3. If ARVIO is served over HTTPS, use an HTTPS Invidious instance. Configure CORS for the actual ARVIO Web origin. The origin setting is shared by all profiles on a connected Private Cloud account; otherwise it is local to the device.
4. Keep the website and Companion behind authentication if desired. The API endpoints used by ARVIO must be reachable without an ARVIO or proxy session because API requests intentionally omit credentials.

### Reverse proxy example (Pomerium)

This example assumes that DNS, TLS and the authenticated catch-all routes already exist. Adapt the hostnames/upstream addresses to your deployment; do not create a second competing public route if one already exists.

```yaml
- from: https://invidious.example.net
  to: http://invidious:3000
  regex: '^(/api/v1/search|/api/v1/videos/[A-Za-z0-9_-]{11}|/api/v1/comments/[A-Za-z0-9_-]{11}|/api/v1/channels/UC[A-Za-z0-9_-]{22}/videos|/api/manifest/dash/id/[A-Za-z0-9_-]{11}|/vi/[A-Za-z0-9_-]{11}/mqdefault\.jpg)$'
  allow_public_unauthenticated_access: true
  cors_allow_preflight: true
  set_response_headers:
    Access-Control-Allow-Origin: "https://arvio.example.net"
    Access-Control-Allow-Methods: "GET, HEAD, OPTIONS"
    Access-Control-Allow-Headers: "Accept, Content-Type, Range"
    Access-Control-Expose-Headers: "Content-Length, Content-Range, Accept-Ranges"
    Vary: "Origin"
```

This rule covers metadata, comments and the standard DASH manifest only. For Web playback, inspect the MPD or HLS playlists and add narrowly scoped routes for the actual proxied media paths (for example `/videoplayback` where used), with the same CORS policy and byte-range forwarding. Companion delivery paths differ by deployment: allow only the media paths necessary for playback, not the Companion internal API, credentials, or admin endpoints. Keep `/watch` and the website catch-all behind your existing authenticated policy if desired. Android regular-video playback uses direct CDN media and does not need the Web proxy routes. Ensure the final response has exactly one `Access-Control-Allow-Origin` header. Anyone who can reach a public path can use it; CORS is not access control. Consider rate limiting and restrict upstream redirects to approved media destinations.

## Playback and supported platforms

On Android, use the microphone in the YouTube search field when a system speech recognizer is available. It uses the same voice-search and microphone permission flow as ARVIO's main search: partial speech fills the field, the final phrase runs a YouTube search, and Back cancels active listening. On TV, move focus toward the end of the search field to reach the microphone. Web supports typed YouTube search.

| Capability | Android mobile / TV | Web |
|---|---|---|
| Search, channel browsing, latest uploads | Yes | Yes |
| Subscriptions, Watch Later, playlists, history management | Yes | Yes |
| Native regular-video playback | Direct Google CDN | Proxied DASH |
| Manual quality, VP9/AV1/Opus, higher resolutions, HDR | Device/stream dependent | Auto and manual DASH representations; browser/stream dependent |
| Native live streams | Conditional on a compatible HLS manifest | Proxied same-origin HLS, browser dependent |
| Playback checkpoints and resume | Yes | Profile-synced playback checkpoints and resume |
| Fullscreen and start-fullscreen preference | Yes | Fullscreen and PiP where supported; start fullscreen best effort |
| SponsorBlock, category-colored timeline and skip controls | Yes, optional | Yes, optional for VOD |
| Global YT search | Configured adult Invidious; legacy search follows build flag and kids filter | Adult-only Invidious |
| Read-only comments | Responsive panel, adults only | Responsive panel, adults only |
| Playback defaults | Device-local | Browser-local |

On Web, selecting a regular video in the dedicated YouTube tab or adult global YT search opens the same ARVIO DASH player. The single VOD seek bar includes validated SponsorBlock markers. The title, playback controls, skip/undo, fullscreen and PiP are overlaid on the video rather than taking up playback space. Open the gear menu for quality, start-fullscreen, Auto skip, category colors and external Invidious fallback. Controls hide after three seconds of playback inactivity and reappear on pointer or keyboard activity; paused playback and focused keyboard controls remain visible. Fullscreen fills the display while preserving the video aspect ratio. Native Web playback records profile-scoped checkpoints on start, every 15 seconds, pause, seek, completion and close, and resumes from the Android-compatible fields. Completed videos reset resume to zero. Closing the player saves asynchronously; closing the entire browser can interrupt the final write. Live and external playback do not record resume checkpoints.

Configure the SponsorBlock server in ARVIO Settings (Web: Sources → YouTube). Edit categories using the YouTube tab on an adult profile. The HTTPS server origin (`youtubeSponsorBlockUrl`) is account-wide; category selections (`youtubeSponsorCategoriesJson`) are per adult. Kids inherit the oldest adult's categories, with a profile ID tie-breaker, and cannot change settings. Explicit empty categories disable skips; an empty server disables SponsorBlock. Guests store preferences locally. The player uses a SHA-256 hash prefix, omits credentials, validates exact video IDs and segment durations, and merges overlapping intervals for skipping. Auto skip, manual skip and undo are per playback; undo does not re-arm automatic skipping. The API must permit CORS from ARVIO Web. Errors or missing segments do not prevent playback.

Live videos attempt native HLS using the existing hls.js library, only when fresh `/api/v1/videos/<id>?local=true` metadata advertises a same-origin HLS manifest. Live playback uses the same overlay controls and automatic quality, without the VOD scrubber, SponsorBlock or resume. The manifest, playlists and media segments must be reachable with CORS and no interactive authentication. Initial request URLs must match the configured instance; browser redirects must be controlled by the deployment. If the instance lacks a compatible proxied HLS manifest, use the external Invidious fallback. Web global YT search remains adult-only; the dedicated kids YouTube tab still requires parent opt-in.

For regular videos, adult profiles can open read-only comments beside the video on larger screens or below it on smaller screens. Comments support Top/Newest and pagination, and are hidden in fullscreen. Kids and live videos have no comments panel. Playback settings beside Playlists let adults and kids change device-local start-fullscreen and default quality; only adults can change the comments default. See [playback defaults and origins](youtube-playback-defaults.md).

If Web history cannot be loaded before playback starts, that session plays without writing history or resume checkpoints. Reopen after Cloud recovery to resume normal tracking. This protects existing saved positions even if connectivity returns mid-video.

### Web proxied DASH (Phase 8a)

Enable video proxying and DASH on your Invidious instance. The Web client fetches fresh `/api/v1/videos/<id>?local=true` metadata and requests a proxied DASH MPD from `/api/manifest/dash/id/<id>?local=true` (or a same-origin Companion manifest URL supplied by the API). ARVIO does not transcode or proxy media. Configure CORS for the ARVIO Web origin on the actual manifest and media paths, including byte-range requests and their responses. Keep the internal Companion API and administrative paths private; do not expose or supply Companion secrets to the browser. Separate-origin Companion delivery is not supported by this initial implementation; use a same-origin reverse proxy or the external player.

If playback fails, inspect the browser Network tab for the MPD, audio/video requests and `206 Partial Content`. Inspect the status and CORS headers, but redact signed query strings. Keep any configured access checks intact. An HTTP 401/403 or a redirect to interactive authentication requires a deployment-specific decision, not a bypass. If DASH is not supported by the browser or the instance does not supply a playable MPD, use **Open in Invidious**. Verify playback, audio, seeking, closing/reopening and that the displayed decoded resolution can exceed 480p when available.

On Android, regular videos default to Auto quality. The selector offers compatible stream resolutions reported by Invidious and supported by the device, including up to 2160p where available. H.264/AAC remains the compatibility path. Native media requests use direct HTTPS Google CDN URLs, bounded reads for known media lengths, and restricted redirects. Signed stream URLs are fetched fresh for playback and are not persisted or included in the metadata cache.

### Android playback controls

The native player starts with its controls hidden. Reveal them by tapping the video on mobile or using the TV remote. The fullscreen button toggles immersive playback; Back closes playback directly and returns to the YouTube screen, even in fullscreen. Back inside an open player options menu dismisses that menu first. Open **YouTube playback options** from the additional button in the native controller (separate from Media3's standard settings gear).

The options include available quality selections, Restart video for regular videos, Start fullscreen, SponsorBlock controls when segments are available, Close, and external playback options. The Start fullscreen preference is saved on the current device and defaults to Off; it is not a Private Cloud setting. Changing quality can depend on the source formats and device capabilities.

### Live-stream limitation

Some Invidious/Companion deployments do not return an `hlsUrl` for active live videos. Check with a currently live video ID:

```sh
curl -fsS 'https://invidious.example.net/api/v1/videos/VIDEO_ID?local=false' |
  jq '{liveNow, hlsAvailable: ((.hlsUrl // "") != ""), error}'
```

If `liveNow` is true and `hlsAvailable` is false, ARVIO cannot start its native HLS player. If the Invidious website also fails, use **Open in video app** on Android or **Open on YouTube** on Web. This is not a reason to enable a public media proxy. Native HLS remains conditional and is not guaranteed until the upstream instance provides a usable manifest. See [Invidious Companion issue #7](https://github.com/iv-org/invidious-companion/issues/7).

## Optional SponsorBlock integration

SponsorBlock supplies community-submitted timestamps for segments within regular YouTube videos. It is optional and disabled until an adult configures a server.

1. Open SponsorBlock in the Android YouTube settings.
2. Enter the HTTPS origin of a compatible SponsorBlock API, for example `https://sponsor.ajay.app` or your own compatible server. Do not include a path, credentials, query string, or fragment.
3. Save the server. Open **SponsorBlock categories** in the YouTube screen and select the categories to skip for the current profile. Sponsor is the default; an explicitly empty selection disables skipping for that profile.
4. Play a regular video with matching community-submitted segments. Selected, validated segments appear as colored intervals on the native seek bar. There is no second timeline. Overlapping categories can appear together.

| Category | API identifier | Timeline color |
| --- | --- | --- |
| Sponsor | `sponsor` | Green |
| Self-promotion | `selfpromo` | Yellow |
| Interaction reminders | `interaction` | Purple |
| Intro / intermission | `intro` | Cyan |
| Outro / end credits | `outro` | Blue |
| Preview / recap | `preview` | Light pink |
| Filler / tangents | `filler` | Orange |
| Non-music sections | `music_offtopic` | Pink |

Automatic skipping starts enabled for each playback session when segments are available. In **YouTube playback options**, toggle Auto skip, choose Skip segment when inside a segment, or choose Undo skip to return to the previous skip position. The per-playback Auto skip toggle is not a synchronized preference. The player displays a brief skip notification. Undo and manual skip require a seekable stream. Live streams are excluded.

The SponsorBlock origin is shared across the connected Private Cloud account; adult profiles have their own category selections. Without cloud synchronization, the configuration is local. Only adults can modify these settings. Disabling the server is an explicit setting and synchronizes across supported Android and Web clients. Both native players perform SponsorBlock skipping for regular videos; external playback does not report skip or resume events to ARVIO.

Kids profiles with YouTube enabled inherit the oldest adult profile's selected SponsorBlock categories (profile ID breaks creation-time ties). This is a live, read-only policy lookup, not a copy of the adult's library: changes apply when the adult's existing settings sync to the device, an explicit empty category selection remains empty, and if no adult or saved selection exists the normal Sponsor-only default applies. The account-wide server disable still applies. Kids cannot edit the instance or category settings; their own history, resume, subscriptions and playlists remain separate. SponsorBlock is not an age filter, and the existing parental YouTube opt-in is unchanged. Per-video skip controls remain session-only.

The Android client queries `/api/skipSegments/<hash-prefix>` with selected categories and the skip action, filters the response for the exact video, and validates segment boundaries before seeking. The selected server receives the hash prefix and normal connection metadata; no ARVIO authentication is sent. This is not anonymity. Requests do not follow redirects and are time-limited; unavailable servers, missing segments, and invalid responses do not block playback. SponsorBlock does not remove advertisements delivered by YouTube itself.

If using a reverse proxy for a self-hosted SponsorBlock API, make the lookup endpoint accessible to Android and Web without interactive sign-in. Keep administrative endpoints protected. Allow CORS from the ARVIO Web origin; Android itself does not require browser CORS.

## Privacy, caching and synchronization

Search results (60 seconds), video details (120 seconds) and initial channel pages (90 seconds) use bounded in-memory caches per provider/screen. Explicit search, refresh and retry actions clear metadata caches. Continuation pages and native playback resolution are fetched fresh. No background feed polling is added. Thumbnails continue using the platform image-loading/cache behavior and Web lazy loading. Cache expiry does not force a refresh of an already visible screen; use Refresh feed when immediate updates are needed.

Private Cloud stores account-wide `youtubeInstanceUrl` and `youtubeSponsorBlockUrl` plus profile-specific `youtubeSubscriptionsJson`, `youtubeHistoryJson`, `youtubeWatchLaterJson`, `youtubePlaylistsJson` and `youtubeSponsorCategoriesJson`. Android checkpoints are contained in the history collection, which retains last-writer-wins semantics. No database migration or new backend endpoints are required. External playback cannot update these checkpoints.

Kids profiles have YouTube disabled unless an adult explicitly enables it. YouTube browsing is not age-filtered by ARVIO; this opt-in grants access to unrestricted videos. Kids cannot modify the instance configuration.

## Troubleshooting

- SponsorBlock is not skipping: confirm the HTTPS server origin, profile categories, Auto skip setting and that the video has matching submitted segments. A 404 is treated as no matching data; verify the device clock and TLS certificate if requests fail. Debug builds log request status and segment count under `ArvioInvidious`; sync diagnostics use `ArvioSponsorBlockSync`. Do not post private server URLs or credentials.
- Missing timeline colors: only selected categories with valid segments are displayed. Try a regular video known to contain multiple selected categories. Live streams and videos without segment data do not show SponsorBlock intervals.

- No Web results: verify HTTPS, the public API route and CORS. Look for failed requests in browser developer tools.
- Android media failure: run `adb logcat -s ArvioInvidious:W`. Error codes and rejected redirects remain logged; routine playback-state sampling has been removed. Debug builds may also show selected codec information at level D. Do not share signed media URLs or credentials in logs.
- Missing higher resolutions or HDR: check the source video, available formats and actual device decoder/display capabilities. Emulators often expose fewer capabilities than physical devices.
- History not appearing on Web: confirm the same account and active profile, then allow the normal Cloud refresh. Native Web playback records history only when its initial history read succeeded. External and live playback do not record resume checkpoints.

## Upgrading an existing Private Cloud deployment

Upgrade the Private Cloud API and Web application from the same release commit as the Android build. The YouTube sync fields reuse existing storage and merge endpoints; no new database schema migration is introduced by this integration. Back up the database and existing encryption keys before upgrading. The Invidious and optional SponsorBlock servers are independent services and are not bundled with ARVIO. See the [release validation checklist](youtube-release-validation.md) before publishing a signed Android update.
