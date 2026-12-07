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
  regex: '^(/api/v1/search|/api/v1/videos/[A-Za-z0-9_-]{11}|/api/v1/channels/UC[A-Za-z0-9_-]{22}/videos|/vi/[A-Za-z0-9_-]{11}/mqdefault\.jpg)$'
  allow_public_unauthenticated_access: true
  cors_allow_preflight: true
  set_response_headers:
    Access-Control-Allow-Origin: "https://arvio.example.net"
    Access-Control-Allow-Methods: "GET, HEAD, OPTIONS"
    Access-Control-Allow-Headers: "Accept, Content-Type"
    Vary: "Origin"
```

Keep the `/watch` page, website catch-all and Companion routes under your existing authenticated policy. Ensure the final API response has exactly one `Access-Control-Allow-Origin` header. Anyone who can reach the public API paths can use them; CORS is not access control. Consider rate limiting at the proxy. No public video proxy or manifest routes are needed for ARVIO's direct native playback implementation.

## Playback and supported platforms

| Capability | Android mobile / TV | Web |
|---|---|---|
| Search, channel browsing, latest uploads | Yes | Yes |
| Subscriptions, Watch Later, playlists, history management | Yes | Yes |
| Native regular-video playback | Direct Google CDN | No |
| Manual quality, VP9/AV1/Opus, higher resolutions, HDR | Device/stream dependent | Invidious website controls |
| Native live streams | Conditional on a compatible HLS manifest | No |
| Playback checkpoints and resume | Yes | View synchronized Android checkpoints |

On Web, clicking a video opens the configured Invidious watch page in a new tab. Authenticate with the reverse proxy if prompted. Details remains inside ARVIO, with Open in Invidious as the first playback action and Open on YouTube last. External playback does not report progress or completion to ARVIO and does not automatically create a history entry.

On Android, regular videos default to Auto quality. The selector offers compatible stream resolutions reported by Invidious and supported by the device, including up to 2160p where available. H.264/AAC remains the compatibility path. Native media requests use direct HTTPS Google CDN URLs, bounded reads for known media lengths, and restricted redirects. Signed stream URLs are fetched fresh for playback and are not persisted or included in the metadata cache.

### Live-stream limitation

Some Invidious/Companion deployments do not return an `hlsUrl` for active live videos. Check with a currently live video ID:

```sh
curl -fsS 'https://invidious.example.net/api/v1/videos/VIDEO_ID?local=false' |
  jq '{liveNow, hlsAvailable: ((.hlsUrl // "") != ""), error}'
```

If `liveNow` is true and `hlsAvailable` is false, ARVIO cannot start its native HLS player. If the Invidious website also fails, use **Open in video app** on Android or **Open on YouTube** on Web. This is not a reason to enable a public media proxy. Native HLS remains conditional and is not guaranteed until the upstream instance provides a usable manifest. See [Invidious Companion issue #7](https://github.com/iv-org/invidious-companion/issues/7).

## Privacy, caching and synchronization

Search results (60 seconds), video details (120 seconds) and initial channel pages (90 seconds) use bounded in-memory caches per provider/screen. Explicit search, refresh and retry actions clear metadata caches. Continuation pages and native playback resolution are fetched fresh. No background feed polling is added. Thumbnails continue using the platform image-loading/cache behavior and Web lazy loading. Cache expiry does not force a refresh of an already visible screen; use Refresh feed when immediate updates are needed.

Private Cloud stores account-wide `youtubeInstanceUrl` and profile-specific `youtubeSubscriptionsJson`, `youtubeHistoryJson`, `youtubeWatchLaterJson` and `youtubePlaylistsJson`. Android checkpoints are contained in the history collection, which retains last-writer-wins semantics. No database migration or new backend endpoints are required. External playback cannot update these checkpoints.

Kids profiles have YouTube disabled unless an adult explicitly enables it. YouTube browsing is not age-filtered by ARVIO; this opt-in grants access to unrestricted videos. Kids cannot modify the instance configuration.

## Troubleshooting

- No Web results: verify HTTPS, the public API route and CORS. Look for failed requests in browser developer tools.
- Android media failure: run `adb logcat -s ArvioInvidious:W`. Error codes and rejected redirects remain logged; routine playback-state sampling has been removed. Debug builds may also show selected codec information at level D. Do not share signed media URLs or credentials in logs.
- Missing higher resolutions or HDR: check the source video, available formats and actual device decoder/display capabilities. Emulators often expose fewer capabilities than physical devices.
- History not appearing on Web: confirm the same account and active profile, then allow the normal Cloud refresh. Web playback itself does not record history.
