# YouTube playback defaults and server origins

Playback settings and SponsorBlock categories are next to Playlists on the YouTube tab. The playback defaults are per device/browser: start in fullscreen, preferred resolution (Auto or a selected maximum starting resolution), and show comments by default. An unavailable preferred resolution uses the closest supported lower resolution or Auto. Manual in-player quality and comment toggles are session-only. Kids with YouTube enabled can change fullscreen and quality defaults, which are shared on the same device/browser. They cannot change the comments default, server URLs or SponsorBlock categories; comments remain hidden for kids; live uses Auto and has no comment panel. Existing start-fullscreen preferences are retained. Web automatic fullscreen remains subject to browser user gesture requirements.

Configure Invidious and SponsorBlock server URLs in ARVIO's main Settings (Web: Sources → YouTube). SponsorBlock categories are saved separately, per adult profile. Server origins are account-wide for Cloud users, local for guests. Deployment defaults are public origins, not secrets: no credentials, paths, tokens, or query strings. Defaults are used only when the stored field is missing, never saved or synced automatically. A user-saved URL overrides the default; an explicitly saved blank disables the server. Existing settings and kids restrictions take precedence.

Android: add optional values to the root `secrets.properties` before building:

```properties
YOUTUBE_DEFAULT_INVIDIOUS_URL=https://invidious.example.net
YOUTUBE_DEFAULT_SPONSORBLOCK_URL=https://sponsorblock.example.net
```

For the private Web image set these runtime variables in the Web service environment or root Compose `.env` file.

```dotenv
YOUTUBE_DEFAULT_INVIDIOUS_URL=https://invidious.example.net
YOUTUBE_DEFAULT_SPONSORBLOCK_URL=https://sponsorblock.example.net
```

Recreate the Web container and reload the browser. The private image uses `/api/selfhost-config` to deliver public HTTPS origins. The old `NEXT_PUBLIC_` names remain runtime fallbacks when the corresponding new setting is empty. Clear both names to remove a deployment default. Saved user choices, including explicit disables, take precedence. A profile that disabled a server can enable it by saving a non-empty origin. No schema change is needed.

Hosted source builds continue using the `NEXT_PUBLIC_` names during compilation. The Android build is separate.
