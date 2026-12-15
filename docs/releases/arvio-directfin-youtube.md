# Release notes — Directfin YouTube integration

Version: unreleased (assign the ARVIO version during normal release preparation).

## Highlights

- Optional Directfin backend for Android mobile, Android TV and Web, alongside
  the existing standalone Invidious integration.
- Authenticated search, thumbnails, video details and playback with progressive
  and adaptive formats, browser-compatible quality/codec selection, captions and
  SponsorBlock controls.
- Adult history and resume, subscriptions and feed, private playlists and Watch
  Later backed by Directfin's shared account storage.
- Kids' YouTube permissions, inherited server/SponsorBlock policy, independent
  playback defaults and ARVIO Cloud history/resume/subscriptions shared with
  standalone Invidious. Guest libraries remain local.
- Web settings aligned with the rest of Settings, profile-scoped credentials,
  native and global search integration, and player/profile cleanup.
- Deterministic calendar timing regression test and translation-source coverage
  fix for language-neutral product names; existing translation thresholds remain.

## Compatibility and upgrade

Full Web integration was validated by the contributor with Directfin v1.6.0 in
production. Browser account access is optional and explicitly enabled in
Directfin. The existing ARVIO Cloud protocol is reused, so this integration does
not require a new Cloud schema or deployment. Device-local Directfin credentials
are not synchronized. Standalone Invidious remains supported.

See [configuration and troubleshooting](../directfin-youtube.md) for required
server configuration, browser policies and credential handling. Not all source
formats, codecs or high resolutions are supported by every browser. Web playlist
reordering and a Directfin kids latest-upload feed are outside this release;
Web kids global YouTube search remains restricted. Page-exit resume writes are
best effort. Application profile restrictions are not a separate security
boundary for a person with access to the inherited credential.

## Validation and release checklist

Contributor-reported validation: full Web npm tests and production build,
Directfin v1.6.0 production deployment, Android/TV and compatible native-client
regressions, progressive/DASH playback (including available 4K), captions,
SponsorBlock, adult cross-client library operations, profile isolation and
kids cross-device Cloud library sync. These are reported results from the
integration work; they do not replace checks on the final PR revision.

Before merging/releasing:

- [ ] Review the complete branch diff against the intended base, including the
  Android and Web integration, tests, Cloud behavior and generated assets.
- [ ] Remove accidental diagnostics, private URLs, keys, generated build output
  and unrelated local changes. Preserve intentional tests and documentation.
- [ ] Run the repository's normal Android build, unit tests and mobile/TV smoke
  tests using the project-supported variants and toolchain.
- [ ] From `web/`, run `npm ci`, `npm test`, `npx tsc --noEmit` and `npm run build`
  using the supported Node version and normal project configuration.
- [ ] Regenerate packaged translations from the complete repository if needed
  (`node scripts/generate-translations.mjs`) and validate their manifest
  (`node scripts/validate-prebuilt-translations.mjs`). Check the production
  prebuilt mode with `ARVIO_TRANSLATION_MODE=prebuilt npm run build`.
- [ ] Confirm both backends still work, including a failed Directfin connection,
  saved settings, profile switches and account service failures.
- [ ] Check progressive/DASH, seeking, quality, fullscreen, captions,
  SponsorBlock, and cleanup across supported clients.
- [ ] Verify adult history/resume, subscriptions/feed, playlists and Watch Later
  against Directfin; confirm older playback leases cannot overwrite new ones.
- [ ] Verify kids history/resume/subscriptions synchronize through ARVIO Cloud,
  remain isolated across children, and never write to the adult Directfin
  library. Check guest-local operation and the YouTube opt-out.
- [ ] Confirm no keys or private infrastructure details appear in logs or
  artifacts; native SID enforcement and proxy/admin policies remain intact.
- [ ] Review CI/security checks and resolve any failures; select the release
  version, publish through normal project release procedures and smoke-test
  deployed builds. Do not publish signing secrets or private configuration.

The incremental Web phase documents are retained as historical implementation
notes. The consolidated guide is the current setup reference.
