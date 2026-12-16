# YouTube with Directfin in ARVIO

ARVIO supports standalone Invidious and a Directfin Invidious-compatible API as
alternative YouTube backends on Android mobile, Android TV and Web. Directfin
is optional; existing standalone Invidious installations do not need to migrate.
This guide describes the completed integration rather than the incremental
phase patches.

## Requirements

For the complete integration described here, use Directfin **v1.6.0 or later
compatible releases**, with remote video access enabled for a dedicated personal
API key. Earlier Directfin releases supported subsets of the integration; use
v1.6.0 as the tested baseline for the Web account library.

Directfin must have a working upstream Invidious installation, including any
Companion service required by that installation, multiuser authorization and
signed media grants. Enable history for synchronized adult account features.
SponsorBlock is optional and requires a working server-side instance. The
YouTube API is separate from the ordinary Jellyfin-compatible home-server API.

## Configure Directfin

Keep the server's existing Invidious listener, upstream, multiuser authorization,
public HTTPS origin and grant-secret settings. For example, the following is an
**addition to an already working multiuser configuration**, not a complete
Directfin configuration:

```dotenv
DIRECTFIN_API_INVIDIOUS=true
DIRECTFIN_INVIDIOUS_AUTH_MODE=multiuser
DIRECTFIN_INVIDIOUS_HISTORY=true
DIRECTFIN_INVIDIOUS_CORS_ALLOWED_ORIGINS=https://arvio.example.invalid
DIRECTFIN_INVIDIOUS_BROWSER_ACCOUNT_ENABLED=true
```

Replace the example origin with the exact Web application origin, including any
non-default port. Do not use wildcards, a trailing slash or a URL path. Multiple
trusted HTTPS origins can be listed comma-separated. Browser account access is
opt-in and can remain disabled for playback-only or native-client deployments.
The server must be configured with an HTTPS public API origin for browser account
access. The existing `DIRECTFIN_YOUTUBE_SPONSORBLOCK_URL` configures optional
SponsorBlock service access on Directfin; do not point ARVIO's Directfin mode
at a separate SponsorBlock API.

If upgrading from v1.5.3 to v1.6.0, the browser account feature introduces no
new database migration (schema 13 remains unchanged). Older upgrades may have
other migration requirements; consult Directfin's release documentation and
back up the database before upgrading. See the
[Directfin v1.6.0 release](https://github.com/mzoookle/directfin/releases/tag/v1.6.0)
for server-specific changes.

### Reverse proxy and browser policy

- Route the configured public API origin to the dedicated Invidious-compatible
  listener (commonly port 8098), not the Directfin Web UI. Pass OPTIONS and the
  required GET, HEAD, POST, PUT, PATCH and DELETE requests to that listener.
- Let Directfin supply CORS headers. Do not add duplicate or wildcard CORS
  headers, enable credentialed CORS, or replace native account origin checks.
- Preserve signed media query strings and HTTP Range requests/responses. Do not
  redirect authenticated API or signed media requests to an interactive login.
  Keep administration routes protected separately.
- If a custom Content Security Policy is enforced on ARVIO Web, allow the exact
  API origin in `connect-src` and `media-src` as needed. Permit `blob:` where
  required for authenticated thumbnails (`img-src`), the in-memory DASH
  manifest (`connect-src`) and MSE/caption tracks (`media-src`). Do not relax
  unrelated policies to make playback work.

## Configure ARVIO

### Android mobile and TV

Open the main Settings > YouTube section as an adult profile, choose Directfin,
enter the public HTTPS origin of the Invidious-compatible listener, and enter
that user's personal Directfin API key. Test the connection and save it. The
saved connection synchronizes through Private Cloud for this adult profile. Android TV
uses the same backend selection and supports remote-control navigation.

### Web

1. Open Settings > YouTube in an adult profile and select Directfin.
2. Enter the Directfin API origin (not the upstream Invidious URL) and a personal
   API key. Choose **Test connection and save**. A failed test preserves an
   existing working connection.
3. Open YouTube, immediately after TV in the navigation, and search or browse
   the adult account library. Global YouTube search also uses the selected
   backend where allowed by the profile.
4. Use Details to inspect a video, or start playback and use the player's gear
   menu for quality, codec, captions and playback preferences.

Web shows a saved-connection indicator without redisplaying the key. Re-enter
it to retest or replace a saved connection. Disconnect removes the synced
credential; switching to Invidious also clears the saved Directfin credential.
Standalone Invidious retains its own instance and SponsorBlock configuration.

## Playback and account features

- Progressive MP4 and static adaptive DASH playback, including automatic or
  manual quality selection and compatible codecs. High resolutions up to 4K
  depend on upstream availability, bandwidth, browser and decoder support.
- Manual/auto-generated captions, fullscreen controls, seeking and SponsorBlock
  timeline markers, automatic/manual skipping and undo where segments exist.
  Directfin supplies captions and SponsorBlock data through authenticated routes.
- Adult history and resume, subscriptions/latest-upload feed, private playlists
  and Watch Later use the Directfin account. Changes are visible to other
  compatible clients using the same Directfin account after refresh/sync.
- History entries are recorded on playback, not simply opening Details. Resume
  uses server-side leases and sequence checks for Directfin adults. Final
  checkpoints on browser exit are best effort. An unavailable account service
  should not prevent otherwise authorized video playback.

Web supports creating, renaming and deleting private playlists, adding/removing
videos and removing individual duplicate occurrences by their entry IDs. It does
not implement playlist reordering in this release. Deleting a mixed local-music
playlist through the Web browser API is guarded to protect those entries.
Directfin is not a transcoder for YouTube; not every codec, live stream or video
will be playable in every client. Progressive fallback requires an available
compatible progressive stream. Unsupported live/HLS or manifest formats are
not guaranteed by this integration.

## Profiles and synchronization

| Data | Adult Directfin | Signed-in kids | Guest kids |
| --- | --- | --- | --- |
| History and resume | Directfin account | ARVIO Cloud profile | Local profile |
| Subscriptions | Directfin account | ARVIO Cloud profile | Local profile |
| Adult Directfin playlists / Watch Later | Directfin account | Not exposed | Not exposed |
| Directfin connection | Adult profile via ARVIO Cloud | Inherited | Inherited |
| Playback defaults | ARVIO Cloud profile | ARVIO Cloud profile | Local profile |
| SponsorBlock categories | Adult profile policy | Inherited adult policy | Inherited adult policy |

Kids must have YouTube explicitly enabled in their profile. They inherit the
eligible adult's backend and connection; the Web owner is the oldest adult
profile, consistent with its SponsorBlock policy. If no eligible connection
exists, Directfin mode does not fall back to another account. Kids cannot edit
server credentials or the inherited SponsorBlock categories, but can adjust
and save their own allowed playback defaults.

Kids' history, millisecond resume positions and subscriptions share the existing
ARVIO YouTube library fields `youtubeHistoryJson` and `youtubeSubscriptionsJson`
with standalone Invidious. With Cloud enabled and the same signed-in profile,
these records synchronize across ARVIO clients using the existing refresh and
mutation mechanisms. A self-hosted Web deployment with Cloud disabled or a
signed-out guest uses local profile storage instead. This does not grant kids
access to the adult Directfin account collections; no kids library operations
are sent to the Directfin browser account API. The Web Directfin kids library
has history and subscriptions, not a latest-upload feed or the adult's playlists.
Web kids global YouTube search remains restricted by the existing profile policy.

The final Cloud behavior supersedes the temporary Phase 5e device-only store.
Existing Cloud data is authoritative for signed-in profiles. Temporary local
Phase 5e records are not merged automatically, which avoids restoring deleted
history or subscriptions. No Cloud schema or deployment change is required for
the final Web integration.

## Credential and security boundaries

Signed-in devices synchronize the Directfin origin and personal key as one
profile setting through the existing account snapshot. Private Cloud encrypts
the PostgreSQL blob at rest. This is not end-to-end encryption. All authenticated
clients of this ARVIO account can read the snapshot. Use a dedicated key and
only trusted devices. Android encrypts its local copy with Keystore. Web caches
it in account/profile localStorage accessible to same-origin scripts. Disconnect
and sync before retiring a device. Revoke the key in Directfin to invalidate
offline copies. Guests remain local.

Deploy API and portal first, then Web and Android/TV. No SQL migration is needed.
Existing device connections import at low priority on sync. Save the intended
connection again on an adult profile to override competing imports. Check
Admin → Profile configuration → YouTube settings. The portal never returns
the stored key. Changing the origin requires a replacement key. Switching to
Invidious removes the synced credential. Missing standalone and SponsorBlock
overrides use account defaults. An empty string disables the override's service.
Save playback preferences once to publish existing device defaults. Quality is
shared between players. Web-specific codec and caption preferences sync between
browsers. Players read defaults when opened.

To verify, save on Web and sync Android. Change the quality on Android and
check another Android device and Web. Disconnect, then reconnect a stale client
and verify the connection stays cleared. Confirm child profiles inherit the
connection and keep separate libraries. Adult history remains in Directfin.

Metadata, captions and SponsorBlock requests use `X-Directfin-API-Key`. Media
requests use time-limited signed Directfin grants; the reusable key is not passed
to the DASH engine. Directfin mode does not fall back to direct upstream media
or SponsorBlock calls from the browser.

Upgrade Directfin with history views before updating ARVIO. Android, TV and Web
send `X-Directfin-Catalog: video` for Directfin history and progress. Configure
the Videre Music connection with `X-Directfin-Catalog: music`. Preserve that
header through proxies and allow it on Web history preflights. Unmarked clients
receive combined history. Verify separation with fresh plays before clearing
history, since older servers or a proxy stripping the header can affect both views.

Adult Web account operations use `/api/v1/browser/account/`, exact allowed HTTPS
Origin, the personal API key and `X-Directfin-Browser-Account: 1`, with credentials
omitted and redirects rejected. The browser API is disabled by default. The
existing native `/login` and `/api/v1/auth/` SID/session requirements are not
relaxed. Both account paths retain server-side transactional permission checks.
Do not log keys, signed grant URLs, cookies, manifests or unredacted headers.

## Troubleshooting

| Symptom | Check |
| --- | --- |
| No GET or OPTIONS in browser network panel | Input validation, browser console/CSP, current deployed Web bundle |
| OPTIONS returns 401 | Listener version, CORS config, proxy forwarding; preflight is not an authenticated GET |
| OPTIONS returns 403 | Exact Web origin, requested method and headers; no wildcard workaround |
| Browser account OPTIONS returns 404 | v1.6.0 listener, browser-account opt-in, initialized multiuser history, public HTTPS origin and proxy route |
| Connection succeeds but playback fails | Available formats, media grant validity, Range forwarding, CSP and supported codecs |
| Adult library fails but search works | Account feature enabled, permissions and proxy routing to browser account API |
| Kids library does not sync | Same signed-in ARVIO account/profile, Cloud enabled and normal profile refresh; do not enable adult Directfin account access for kids |
| No captions or SponsorBlock segments | Video has matching caption tracks/segments, upstream and optional server-side SponsorBlock configuration |

A credential-free preflight check for the adult history endpoint (substitute
both example origins locally):

```sh
curl -i -X OPTIONS \
  'https://directfin.example.invalid/api/v1/browser/account/history?page=1&max_results=25' \
  -H 'Origin: https://arvio.example.invalid' \
  -H 'Access-Control-Request-Method: GET' \
  -H 'Access-Control-Request-Headers: x-directfin-api-key,x-directfin-browser-account'
```

An enabled correctly configured endpoint returns 204 with the exact allowed
origin. The actual GET must still authenticate. Never paste real keys or signed
media URLs into bug reports.

For release verification and known scope limits, see the
[consolidated release notes](releases/arvio-directfin-youtube.md).
