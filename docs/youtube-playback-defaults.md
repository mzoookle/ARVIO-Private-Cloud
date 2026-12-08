# YouTube playback defaults and server origins

Playback settings and SponsorBlock categories are next to Playlists on the YouTube tab. The playback defaults are per device/browser: start in fullscreen, preferred resolution (Auto or a selected maximum starting resolution), and show comments by default. An unavailable preferred resolution uses the closest supported lower resolution or Auto. Manual in-player quality and comment toggles are session-only. Kids cannot edit the adult configuration and comments remain hidden for kids; live uses Auto and has no comment panel. Existing start-fullscreen preferences are retained. Web automatic fullscreen remains subject to browser user gesture requirements.

Configure Invidious and SponsorBlock server URLs in ARVIO's main Settings (Web: Sources → YouTube). SponsorBlock categories are saved separately, per adult profile. Server origins are account-wide for Cloud users, local for guests. Deployment defaults are public origins, not secrets: no credentials, paths, tokens, or query strings. Defaults are used only when the stored field is missing, never saved or synced automatically. A user-saved URL overrides the default; an explicitly saved blank disables the server. Existing settings and kids restrictions take precedence.

Android: add optional values to the root `secrets.properties` before building:

```properties
YOUTUBE_DEFAULT_INVIDIOUS_URL=https://invidious.example.net
YOUTUBE_DEFAULT_SPONSORBLOCK_URL=https://sponsorblock.example.net
```

Web: add optional values to `web/.env` or the build environment before `npm run build`:

```dotenv
NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL=https://invidious.example.net
NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL=https://sponsorblock.example.net
```

These client-visible environment variables are embedded at build time. Changing them requires rebuilding; user changes via Settings do not. Never put credentials in them. HTTPS and CORS requirements for Web are unchanged. If a profile previously disabled a server, explicitly save a non-empty origin to enable it again. No schema migration is necessary.
