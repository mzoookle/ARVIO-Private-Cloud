# YouTube playback defaults and server origins

Playback settings and SponsorBlock categories are next to Playlists on the YouTube tab. The playback defaults are per device/browser: start in fullscreen, preferred resolution (Auto or a selected maximum starting resolution), and show comments by default. An unavailable preferred resolution uses the closest supported lower resolution or Auto. Manual in-player quality and comment toggles are session-only. Kids with YouTube enabled can change fullscreen and quality defaults, which are shared on the same device/browser. They cannot change the comments default, server URLs or SponsorBlock categories; comments remain hidden for kids; live uses Auto and has no comment panel. Existing start-fullscreen preferences are retained. Web automatic fullscreen remains subject to browser user gesture requirements.

Configure Invidious and SponsorBlock server URLs in ARVIO's main Settings (Web: Sources → YouTube). SponsorBlock categories are saved separately, per adult profile. Server origins are account-wide for Cloud users, local for guests. Deployment defaults are public origins, not secrets: no credentials, paths, tokens, or query strings. Defaults are used only when the stored field is missing, never saved or synced automatically. A user-saved URL overrides the default; an explicitly saved blank disables the server. Existing settings and kids restrictions take precedence.

Android: add optional values to the root `secrets.properties` before building:

```properties
YOUTUBE_DEFAULT_INVIDIOUS_URL=https://invidious.example.net
YOUTUBE_DEFAULT_SPONSORBLOCK_URL=https://sponsorblock.example.net
```

Web: for source builds add optional values to `web/.env` or the build environment before `npm run build`. For the repository Compose deployment put them in the root `.env` (or exported environment); Compose passes them to the Web image build:

```dotenv
NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL=https://invidious.example.net
NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL=https://sponsorblock.example.net
```

For Compose, rebuild and recreate `arvio-web` after changing them (for example `docker compose build arvio-web` then `docker compose up -d arvio-web`). An unset or blank build argument provides no default. Existing user overrides and explicit disables are unchanged.

These client-visible environment variables are embedded at build time. Changing them requires rebuilding; user changes via Settings do not. Never put credentials in them. HTTPS and CORS requirements for Web are unchanged. If a profile previously disabled a server, explicitly save a non-empty origin to enable it again. No schema migration is necessary.
