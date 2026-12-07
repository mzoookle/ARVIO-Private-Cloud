# Release notes — Self-hosted YouTube integration

This release adds a configurable Invidious integration to ARVIO Private Cloud. A separately operated Invidious instance is required.

## What's new

- Dedicated YouTube browsing, search, channel uploads, subscriptions, Watch Later, custom playlists and history.
- Private Cloud synchronization of supported YouTube library state and settings, with profile-specific access controls.
- Native Android mobile and Android TV playback, automatic/manual quality selection, resume, restart, and device-dependent support for higher resolutions and codecs including 4K, HDR, VP9, AV1 and Opus.
- Fullscreen playback, a device-local Start fullscreen preference and an integrated YouTube playback options menu.
- Optional SponsorBlock-compatible API support, eight selectable categories, category-colored segments on one native timeline, auto/manual skipping and undo.
- Bounded metadata caching, restricted media redirects, and automated tests for playback, synchronization and SponsorBlock.

## Limitations

- Web opens the configured external Invidious watch page; external playback does not record native checkpoints.
- Native SponsorBlock and the integrated playback controls are Android-only.
- Live playback requires a usable upstream HLS manifest; available formats depend on the source and device.
- YouTube is disabled by default for kids profiles. Adult opt-in is not content filtering.

## Upgrade

Upgrade the Private Cloud API, Web and signed Android app together. The YouTube integration introduces no database schema migration. Preserve the existing signing identity and use a higher private version code. See the [Invidious guide](invidious-youtube.md) and [release validation checklist](youtube-release-validation.md).
