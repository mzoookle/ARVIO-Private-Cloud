# YouTube / Invidious release validation

Release candidate: feature branch `feat-Youtube-by-Invidious-API`, including all tested changes through Phase 7d3 (native player menu). The reviewed feature-code baseline is `c2007a22ab3cac4a69ce2a602b10320a3e860ec7`. Record the exact final commit SHA and version below; all checks begin unverified.

- Candidate SHA: TBD
- Private APK version name / version code: TBD (must exceed deployed version code)
- Android phone / TV device and OS: TBD
- Web browser: TBD

## Source and build gates

- [ ] All tested Phase 7 changes and documentation are committed locally; no untracked required source/resources/tests. Push only when ready to open the PR.
- [ ] Compare feature branch against main, review final diff, and inspect for credentials, hostnames, signed media URLs and build artifacts.
- [ ] Run `git diff --check main...HEAD` (use updated `origin/main` if appropriate).
- [ ] From repo root: `./gradlew :app:testSideloadDebugUnitTest :app:assembleSideloadDebug`.
- [ ] From `web/`: `npm ci`, `npm test`, `npm run build` (full repository needed for translations).
- [ ] From `netlify-auth-site/`: `npm ci`, `npm test`, `npm run private-cloud:test`.
- [ ] Review PR CI for the exact candidate and resolve failures. Do not treat absent checks as passes.

## Functional acceptance

- [ ] Android mobile and physical Android TV: configure Invidious, browse, search, open details, channel uploads, pagination and refresh.
- [ ] Subscriptions, Watch Later, playlists and history synchronize between same-profile clients; separate profiles remain isolated.
- [ ] Children cannot edit shared provider configuration; YouTube is disabled for kids by default. Explicit adult opt-in is not content filtering.
- [ ] Native Android video plays, pauses and seeks; changing quality retains position; resume/checkpoints synchronize; completion behaves correctly.
- [ ] Check H.264/AAC fallback; test VP9/AV1/Opus, 1440p/2160p and HDR on capable hardware. Mark unavailable capabilities N/A with reason.
- [ ] Live HLS plays when a compatible manifest exists; when missing, native playback reports the limitation and external fallback works.
- [ ] Web search, details and external Invidious playback work; external playback does not create native history/checkpoints.
- [ ] SponsorBlock disabled, unavailable, no-segments and empty-category cases leave normal playback intact.
- [ ] SponsorBlock origin syncs account-wide; explicit disable persists across devices; category settings remain profile-specific (including empty selections).
- [ ] Mixed SponsorBlock categories retain separate colors on a single native seek bar, including pink non-music sections.
- [ ] Auto skip, manual skip and undo work; disabled categories do not skip; replay, seeks and quality switching do not cause skip loops.
- [ ] ARVIO player-options button and original Media3 gear remain usable on phone and TV, including fullscreen; back closes menu and restores focus.
- [ ] Playback starts with controls hidden; tapping the video or pressing a D-pad key reveals them. Normal pause/resume and the player gear/options remain usable.
- [ ] Fullscreen toggle and start fullscreen preference work; one Back press during playback closes the player in either presentation mode, restores system bars, and preserves the resume checkpoint.
- [ ] YouTube search microphone appears on speech-capable Android devices; verify permission grant/denial, partial text, automatic final search, cancel on Back, and D-pad focus/activation. Confirm typed search still works and no microphone is shown on unsupported devices.
- [ ] Redundant YouTube page heading is absent on Android and Web; navigation and instance settings remain reachable.
- [ ] Restart app, switch profile and reconnect cloud; check settings persistence and library integrity.
- [ ] Regression: normal movies/TV playback, themed episode-only watched indicator, music server settings/search, Live TV and account sign-in remain working.

## Deployment and publication

- [ ] Merge the validated PR and tag the release commit before publication. Rebuild and validate if the merge changed source; confirm all published components correspond to that release.

- [ ] Back up PostgreSQL, encryption keys and current update metadata; retain previous container images and signed APK.
- [ ] Deploy/rebuild Private Cloud API and Web from candidate together, since sync merge and web client code changed. No new database migration expected for this feature; confirm final diff.
- [ ] Verify cloud health, sign-in, sync and proxy routing; do not expose Invidious Companion/admin or signed media URLs.
- [ ] Build a signed private APK with `./gradlew :app:assembleSideloadRelease -PprivateVersionName=VERSION -PprivateVersionCode=CODE` (replace placeholders) or use the repository's `build_android_release` helper in non-direct-publish mode.
- [ ] Verify the final APK package (`com.arvio.tv.private`), version name/code, signing certificate continuity and SHA-256; test upgrade over existing signed install.
- [ ] Prepare release attestation using the existing `private-cloud-updates/prepare_admin_upload.py` workflow; publish through the admin portal or documented local publisher only after validation.
- [ ] Upload APK before publishing `latest.json`; check its HTTPS download, SHA-256 and signature, then test the in-app update on a noncritical device.

Rollback: retain previous backend/web images and update manifest; restore server components together if necessary. Android normally rejects version-code downgrades; do not recommend uninstalling a user's app as a routine rollback. Prefer a corrected signed build with a higher version code. Do not restore an old database indiscriminately over newer user data.
