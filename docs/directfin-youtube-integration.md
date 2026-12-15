# Directfin YouTube integration — Phase 1a (Android transport)

The existing Invidious provider remains the default. This increment introduces
an explicit, HTTPS-only Directfin connection and signed-media playback mode;
it does not yet expose a settings control, persist a credential, switch the
active provider, or synchronize account data. Existing UI behavior is unchanged.

Use the Directfin Invidious-compatible API origin (the HTTPS origin routed to
port 8098), not the Web origin or a path prefix. Obtain a dedicated personal
Invidious API key from Directfin's account screen. The metadata API takes
`X-Directfin-API-Key`; stream URLs are account-bound `df` grants. Never send
ARVIO tokens or the reusable Directfin key to the media player. Directfin mode
only accepts HTTPS `/videoplayback?df=...` URLs on the configured exact origin
and never follows a redirect or falls back to external CDN streaming. Use
normal HTTP Range requests, not CDN query-based ranges. Synthetic local-music
IDs are excluded from the YouTube provider. Live/HLS remains unsupported in
Directfin mode.

The next increment must connect the settings UI, secure device-local key
storage, profile-aware selection, and dedicated authenticated image loading;
never put the key in the existing cloud-synchronized instance URL or an image
URL. Do not use global image request headers. Account history, subscriptions,
playlists and Web parity remain separate increments. Preserve existing kids
profile restrictions; do not grant access via a shared adult credential.

Run from the Android repository root:

```
./gradlew :app:testDebugUnitTest --tests 'com.arflix.tv.youtube.*'
./gradlew :app:assembleDebug
```

These are transport/contract tests; real playback and account isolation must
be tested after the UI and secure credential integration is wired in.
