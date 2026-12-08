# Release notes — YouTube and Android maintenance

Draft for the next private ARVIO release. Set the final version, commit and publication date after release validation.

## YouTube
- Dedicated YouTube browsing, search, channel uploads, subscriptions, Watch Later, playlists and history. An independently operated Invidious instance is required.
- Native Android mobile and TV playback, restart, and device-dependent higher resolutions and codecs (4K, HDR, VP9, AV1, Opus).
- Native Web DASH playback and compatible proxied live HLS, with automatic/manual quality, fullscreen and picture-in-picture where supported.
- Shared native player from the dedicated YouTube tab and global YT search. Android voice search and TV remote navigation improvements.
- Profile-scoped history and cross-device resume; protect saved Web checkpoints when history is unavailable at playback startup.
- SponsorBlock on Android and Web: category-colored timeline, automatic skip, manual skip and undo. Kids inherit the oldest adult profile's selected categories.
- Read-only responsive comments for adult profiles; sort Top/Newest and load more without interrupting playback.
- Device-local playback settings beside Playlists, including fullscreen, preferred resolution and adult-only comments default. Kids can change fullscreen and quality.
- Optional build-time Invidious and SponsorBlock origins, with user overrides and explicit disables retained.

## Maintenance and deployment
- Bounded metadata caching, restricted media destinations and regression coverage for playback, synchronization and SponsorBlock.
- Android Gradle/AGP, Kotlin and SDK updates; verify signed upgrade, existing media playback and account synchronization before publication.
- Web container build forwards optional public YouTube origins; blank defaults do not enable a placeholder service.
- Private sideload release builds require a configured release signing keystore.
- No new database migration for the YouTube changes. Keep prior signed APK, container images and update metadata; do not downgrade an installed APK by uninstalling it.

## Known limitations
- Native Web playback requires proxied manifests/media with compatible CORS and supported browser codecs. Live HLS depends on the instance. Fullscreen and PiP depend on browser APIs.
- External playback and live videos do not report resume checkpoints. Closing the browser may interrupt a final asynchronous checkpoint.
- YouTube is disabled for kids unless an adult opts in; the dedicated Invidious tab is not an age filter. Kids cannot edit instance URLs, SponsorBlock categories or comments defaults.
- Default origins are public build configuration, not credentials. Rebuild Web after changing them.

See [Invidious setup](invidious-youtube.md), [playback defaults](youtube-playback-defaults.md) and [release validation](youtube-release-validation.md).
