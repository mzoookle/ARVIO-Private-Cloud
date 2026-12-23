<div align="center">

# ARVIO Private Cloud

**Your media experience. Your accounts. Your infrastructure.**

A self-hosted cloud, account portal, web application, and private Android update channel for **[ARVIO](https://github.com/ProdigyV21/ARVIO)**.

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Upstream: ARVIO](https://img.shields.io/badge/Upstream-ARVIO-555?logo=github)](https://github.com/ProdigyV21/ARVIO)
[![Self-hosted](https://img.shields.io/badge/Deployment-Self--hosted-2c8a77)](#quick-start)

**[Install packages](distribution/install.md)** · **[Build locally](#quick-start)** · **[Features](#features)** · **[Configuration](#configuration-reference)** · **[Android releases](#build-and-distribute-the-android-app)** · **[Troubleshooting](#troubleshooting)**

</div>

> ***IMPORTANT***
>
> This is an **independent, community-maintained fork** of ARVIO, not the official ARVIO Cloud service. It is aimed at people who want to operate their own accounts, synchronization backend, authentication, and APK distribution infrastructure. It is not affiliated with or endorsed by the upstream maintainers.
>
> This is **NOT** a simple deployment and is more complex than most docker image hosting. We suggest using the official ARVIO's cloud infrastructure for most use cases. They have gone through alot of work and kept their fees low with understandable paywalls. Supporting their team and development is the easiest way to get this functionality and keep the project going. :heart: for their team. 
>
> **No media is provided.** You must supply your own authorized content, playlists, home servers, third-party accounts, and API credentials.

## Why Private Cloud?

ARVIO is a media hub for Android, Android TV, and the browser. This fork keeps the client experience while moving the account and synchronization infrastructure under **your hardware and control**.

Instead of using the hosted ARVIO account service, you can deploy your own PostgreSQL-backed API, sign in using local accounts or your own OIDC provider, synchronize supported profiles and settings, and distribute independently signed Android builds through your own update server.

The backend and frontend are separate services behind **one public HTTPS hostname**. You can run them together with the root Compose file, or adapt the services to Docker, Incus Compose, Buildah, or another OCI-compatible environment.

## Features

| Area | Included in this fork |
| --- | --- |
| **Private Cloud** | Self-hosted account API; PostgreSQL-backed, encrypted synchronization of supported profiles, settings, add-ons, and associated state |
| **Authentication** | Email/password accounts, configurable registration, Keycloak-compatible OpenID Connect (assuming other OIDC providers as well), account linking, and TV pairing |
| **Administration** | Admin portal for accounts, password resets, device inventory, account maintenance, and signed APK release uploads |
| **Profiles** | Profile-specific add-on/settings synchronization; kids-profile Live TV permission controls and client UI adjustments |
| **Tracking integrations** | Self-hosted provider credential coordination for supported SIMKL and WeTrakR flows, plus existing client integrations |
| **Playback improvements** | Source-selection preferences, Start Over behavior, and device-specific audio-effect compatibility handling in modified Android clients |
| **YouTube via Invidious** | Self-hosted YouTube browsing, synchronized personal libraries, native Android playback, fullscreen controls, and optional SponsorBlock integration. Web opens the external Invidious player. See the [setup guide](docs/invidious-youtube.md). |
| **Web application** | Browser-based ARVIO with configurable Private Cloud integration and persistent supported provider sessions |
| **Private Android updates** | Separately identified sideload app, signed release checks, HTTPS manifest, APK integrity verification, and self-hosted downloads |
| **Operations** | Root Compose configuration, root `.env.example`, automatic PostgreSQL migrations, health checks, and single-hostname routing |

Features and supported settings differ between Android and Web, and some player capabilities depend on hardware, codecs, browsers, and external services. This fork is under active development; test an upgrade on a noncritical device before a broader rollout.

### What this project does *not* provide

- Movies, TV shows, IPTV subscriptions, debrid services, or access to copyrighted streams.
- TMDB, Trakt, SIMKL, WeTrakR, MDBList, or Keycloak accounts/credentials.
- A built-in TLS certificate issuer or public reverse proxy. **You** provide HTTPS and routing.
- An assurance that all browser codecs and all Android devices support every source.
- A replacement for the API and service providers you intentionally connect to; those integrations still communicate externally.

## Architecture

One hostname, independent internal containers:

```text
                      https://arvio.example.net
                                │
                   HTTPS reverse proxy (e.g. Pomerium)
                                │
          ┌─────────────────────┼────────────────────────┐
          │                     │                        │
       /  + /api/*         /api/cloud/*              /portal/*
       ARVIO Web            Private Cloud           Auth portal
       Next.js :3000        Node.js :3000            NGINX :8080
          │                     │                        │
          ├─────────────────────┼───────────┐            │
          │                     │           │            │
          │                 PostgreSQL   /updates/*       │
          │                  :5432       NGINX :8080      │
          │                                  │            │
          └──────────────────────────────────┴────────────┘
```

| Public URL | Destination | Proxy behavior |
| --- | --- | --- |
| `https://arvio.example.net/` | Web frontend | Preserve path |
| `https://arvio.example.net/api/*` | Web's built-in API routes, **except** `/api/cloud/*` | Preserve path |
| `https://arvio.example.net/api/cloud/*` | Private Cloud API | Strip `/api/cloud` before forwarding |
| `https://arvio.example.net/portal/` | Authentication portal | Strip `/portal` before forwarding |
| `https://arvio.example.net/portal/admin` | Administrator interface | Apply your admin access policy |
| `https://arvio.example.net/updates/latest.json` | Update server | **Preserve `/updates`** |
| `https://arvio.example.net/updates/*.apk` | Update server | **Preserve `/updates`** |

> ***TIP***
>
> Explicitly redirect `/portal` to `/portal/`. The trailing slash matters for the portal's static content. Also keep `/api/cloud/` more specific than the Web application's regular `/api/` routes.

**Security note:** A single hostname is a single browser origin. Protect admin actions in the API as well as at the reverse proxy; path prefixes alone are not security boundaries.

## Requirements

**Server**

- A Linux server with Docker Engine + Compose v2, or an equivalent OCI/container environment such as Incus Compose.
- A public hostname, DNS, a valid HTTPS certificate, and a reverse proxy capable of prefix routing and upstream rewrites.
- Persistent storage for PostgreSQL, session state, and any private APK releases.
- Network access to the external metadata and tracker services you choose to use.
- PostgreSQL 17 is provided by the root Compose file; you can instead connect to your own PostgreSQL server if you adapt the Compose configuration.
- An OIDC provider (such as Keycloak) **only if you want SSO**.

**Building Android releases** (optional for server-only deployment)

- JDK 17, Android SDK/build tools, and the repository's Gradle wrapper.
- A privately controlled Android release keystore.
- Python 3, OpenSSL, `apksigner`, and `apkanalyzer` for release validation and attestation.

**Building Web translations** (when required)

- Node.js 22/npm and the **complete repository**, including Android translation resources.

## Repository map

```text
ARVIO-Private-Cloud/
├── README.md
├── LICENSE
├── .env.example                 # Root configuration template
├── compose.yaml                 # Root service orchestration
├── app/                         # Android + Android TV application
├── web/                         # Next.js web app
│   └── private-cloud.Dockerfile # Standalone Web container image
├── netlify-auth-site/
│   ├── Dockerfile               # Auth portal container
│   ├── nginx-portal.conf
│   ├── index.html, admin.html, ...
│   └── private-cloud/
│       ├── Dockerfile           # Private Cloud API container
│       ├── server.js
│       ├── migrate.js            # Startup PostgreSQL migrations
│       └── migrations/           # Canonical self-hosted SQL migrations
├── private-cloud-updates/
│   ├── nginx.conf               # Static update/download service
│   ├── prepare_admin_upload.py  # Create signed release attestation
│   ├── publish_release.py       # Optional local release publishing
│   └── releases/                # Persistent published files (host path)
├── build_android_release        # Interactive private APK release helper
└── secrets.defaults.properties  # Android build configuration template
```

`netlify-auth-site` is a **historical directory name**. The Private Cloud API and portal run in your own containers; you do not need a Netlify account to run them.

## Container releases

Maintainers can [release all three containers from GitHub Actions](distribution/releasing.md) after merging a pull request. The default dry run tests the images locally on the runner. Publishing and updating latest are separate selections. Private Android updates remain independent.

## Quick start

For prebuilt Linux amd64 images, follow the [GHCR installation and upgrade guide](distribution/install.md).
It covers first install, switching an existing stack, backups and rollback. Maintainers should also follow the [release checklist](distribution/release-checklist.md).
The steps below build from source.

The steps below use Docker Compose from the repository root. For Incus Compose, translate the Compose/build and network details to your environment; the application settings and URL contract remain the same.

### 1. Clone and prepare the environment

```bash
git clone https://github.com/mzoookle/ARVIO-Private-Cloud.git
cd ARVIO-Private-Cloud
cp .env.example .env
chmod 600 .env
```

Edit `.env`. At minimum you must provide:

| Setting | Purpose |
| --- | --- |
| `HOST_NAME` | Bare public DNS name, **without** `https://` or a trailing slash |
| `POSTGRES_PASSWORD` | Password for the bundled PostgreSQL service |
| `ARVIO_DATABASE_URL` | PostgreSQL connection string, typically `postgresql://arvio:PASSWORD@db:5432/arvio_cloud` |
| `ARVIO_AUTH_SECRET` | Stable server authentication secret |
| `ARVIO_BLOB_ENCRYPTION_KEY` | Stable encryption key for synced blobs |
| `ARVIO_CREDENTIAL_ENCRYPTION_KEY` | Stable encryption key for provider credentials |
| `APP_ANON_KEY` | Shared app key used by the supported client/server flows |
| `TMDB_API_KEY` | Your own TMDB API key; required by the current Web Compose configuration |

Generate **different** keys for each field. For example:

```bash
openssl rand -hex 32      # POSTGRES_PASSWORD (URL-safe hex)
openssl rand -hex 32      # ARVIO_AUTH_SECRET
openssl rand -hex 32      # ARVIO_BLOB_ENCRYPTION_KEY
openssl rand -base64 32   # ARVIO_CREDENTIAL_ENCRYPTION_KEY (base64, NOT hex)
openssl rand -hex 32      # APP_ANON_KEY
```

Copy the generated values into `.env` manually. In the database URL, use the same PostgreSQL password and the service name `db` for the bundled database. If using a password with URL-special characters, percent-encode it in the connection string.

> ***CAUTION***
>
> **Back up the encryption keys.** Losing `ARVIO_BLOB_ENCRYPTION_KEY` or `ARVIO_CREDENTIAL_ENCRYPTION_KEY` can make the corresponding backed-up data impossible to decrypt. Regenerating them after an installation is in use is **not** a routine password change.

### 2. Choose your sign-in method

The template defaults to disabled public signups and disabled OIDC. That is a safe security baseline, **but you must configure an account creation method to log in for the first time**.

For a simple private installation, temporarily enable registration:

```dotenv
ARVIO_ALLOW_SIGNUP=true
ARVIO_OIDC_ENABLED=false
```

Create your first account through the portal, then turn public registration back off. Set `ARVIO_ADMIN_EMAILS` to the intended administrative account if using email-based admin authorization, or configure the OIDC admin group described below. Do not leave registration open on a public deployment unintentionally.

For Keycloak, see [Single sign-on](#single-sign-on-with-keycloak).

### 3. Optional private Android updates

The default stack needs no APK files, release mounts or signing credentials. Skip this step and the /updates proxy route for server-only deployments. See [container verification](distribution/cloud-portal.md).

**Existing installations serving private updates** should add the following line to their Linux Compose .env before recreating services. This keeps the shared release directory, public key mount and update server active. Keep existing keys and files.

```dotenv
COMPOSE_FILE=compose.yaml:compose.android.yaml
```

Alternatively, use `docker compose -f compose.yaml -f compose.android.yaml` for every command. New installations enabling uploads can initialize the directory and key once. Ensure the container's node user can write the release directory.

```bash
mkdir -p private-cloud-updates/releases/updates
openssl genpkey -algorithm ED25519 -out release-attestation.key
openssl pkey -in release-attestation.key -pubout -out release-attestation.pub
chmod 600 release-attestation.key
```

Store `release-attestation.key` safely **outside the Git repository before publication**. Compose mounts only `release-attestation.pub` into the API. `ARVIO_RELEASE_ATTESTATION_PUB_FILE` and `ARVIO_RELEASES_DIR` in `.env` can be changed to absolute host paths.

The update upload workflow also requires your APK's release signing certificate fingerprint in `ARVIO_RELEASE_SIGNING_CERT_SHA256`. You can set that after building the first signed APK, before publishing an update.

### 4. Configure HTTPS routing

Point `HOST_NAME` to your reverse proxy. Configure the applicable route families shown in [Architecture](#architecture). Pomerium is one supported choice, not a requirement.

Important rules:

- `/portal/` and `/api/cloud/` **remove** their respective public prefixes on the way upstream.
- `/updates/` **does not** remove its prefix. The update NGINX root serves `updates/latest.json` and APKs beneath it.
- Existing `/api/*` Web routes must still reach Next.js; do not send all `/api/*` traffic to Private Cloud.
- Android update manifest and APK downloads must both be reachable over HTTPS **without an interactive login**, and must use the **same hostname**.
- Restrict `/portal/admin` and administrator API endpoints with your proxy/admin group rules, and retain backend authorization checks.
- Preserve client IP/protocol forwarding headers, request sizes, and timeouts needed for APK uploads.

### 5. Validate and launch

```bash
# Validate variable interpolation and Compose structure.
docker compose --env-file .env config -q

# Build and start PostgreSQL and application containers.
docker compose --env-file .env up -d --build

# Inspect status and startup errors.
docker compose ps
docker compose logs --tail=100 arvio-cloud arvio-portal arvio-web
```

There are no public port mappings in the root Compose file: the services are intended to be reached through **your existing reverse proxy/network**. If the proxy runs in another Compose project or Incus project, connect the networks explicitly; container names alone do not provide cross-network reachability.

### 6. Verify the deployment

Replace the example hostname with yours:

```bash
curl -i https://arvio.example.net/
curl -i https://arvio.example.net/api/selfhost-config
curl -i https://arvio.example.net/portal/
curl -i https://arvio.example.net/portal/portal-config.js
# Only when hosting private Android updates
curl -i https://arvio.example.net/updates/latest.json
```

The update manifest may return `404` **before your first APK is published**; the important initial test is that `/updates/` routes to the update service rather than the Web app or Keycloak. `/portal/oidc/callback` without a login state may show an expected authentication error, but should not be an unrelated Web 404.

After login, verify profile creation, profile sync in a second browser, TV pairing, and provider connections you intend to use.

## Configuration reference

Use the repository's **[root `.env.example`](.env.example)** as the authoritative list of configurable values. It covers:

| Group | Representative variables | Notes |
| --- | --- | --- |
| Public URLs | `HOST_NAME`, `PROTOCOL` | `https` for public deployments; the private Web image derives its endpoints from the HTTPS browser origin |
| Database | `POSTGRES_PASSWORD`, `ARVIO_DATABASE_URL`, `ARVIO_DB_POOL_MAX` | Compose maps one DSN to both API variable names |
| Security | `ARVIO_AUTH_SECRET`, `ARVIO_BLOB_ENCRYPTION_KEY`, `ARVIO_CREDENTIAL_ENCRYPTION_KEY`, `APP_ANON_KEY` | Persist and back up; different formats for different keys |
| Accounts | `ARVIO_ALLOW_SIGNUP`, `ARVIO_ADMIN_EMAILS` | Avoid public signups when not needed |
| OIDC | `ARVIO_OIDC_ENABLED`, `ARVIO_OIDC_ISSUER`, `ARVIO_OIDC_CLIENT_ID`, `ARVIO_OIDC_CLIENT_SECRET`, `ARVIO_OIDC_ADMIN_GROUP` | Optional; requires a correctly configured IdP |
| Android releases | `ARVIO_RELEASES_DIR`, `ARVIO_RELEASE_ATTESTATION_PUB_FILE`, `ARVIO_RELEASE_SIGNING_CERT_SHA256` | Public attestation key goes to server; private key stays with builder |
| Metadata / trackers | `TMDB_API_KEY`, `TRAKT_CLIENT_ID`, `TRAKT_CLIENT_SECRET`, `SIMKL_V2_CLIENT_ID`, `WETRAKR_CLIENT_ID`, `MDBLIST_CLIENT_ID` | Supply your own provider-issued credentials |
| Networking | `ALLOW_PRIVATE_PROXY`, `ARVIO_TRUSTED_PROXY_CIDRS` | Enable private LAN proxy access only with a clear need and appropriate controls |
| Optional email | `RESEND_API_KEY`, `AUTH_EMAIL_FROM` | Mail delivery is optional; manual/admin password reset remains an alternative |

**`.env` vs Android configuration:** Compose reads root `.env` for substitution; it does **not** automatically rewrite values compiled into Android. Android builds use `secrets.properties` or Gradle properties. The private Web image reads deployment URLs at runtime. Update the portal, backend origin settings, proxy, and OIDC redirect URIs together when changing hostnames.

### Single sign-on with Keycloak

Configure an OIDC client in your realm (a confidential client is appropriate for the server-side exchange), then set the issuer, client ID, and client secret in `.env`.

The expected callback is:

```text
https://arvio.example.net/portal/oidc/callback
```

Allow this exact URI in **Valid Redirect URIs** and configure the appropriate Web Origin settings in Keycloak. If granting admin access through groups, expose the groups claim in the ID token/user-info response and set `ARVIO_OIDC_ADMIN_GROUP` to your intended group (the example is `/arvio`).

The API also generates TV pairing verification links based on the portal base URL. With the current Compose setup, this resolves to:

```text
https://arvio.example.net/portal
```

Test browser SSO, account linking, admin permissions, and TV pairing separately; successfully logging in does not by itself prove group-based admin authorization.

## PostgreSQL migrations

The API image launches:

```sh
node private-cloud/migrate.js && exec node private-cloud/server.js
```

The runner reads SQL migrations in `netlify-auth-site/private-cloud/migrations/`, applies unapplied files, and records filename/checksum in `public.arvio_schema_migrations`. It uses an advisory lock to avoid concurrent migration attempts. An unsuccessful migration stops API startup rather than letting the service run with a partial schema.

You should **not** run the original hosted Netlify database migrations to bootstrap the private API. The self-hosted migration directory is the canonical source.

To inspect migration startup:

```bash
docker compose logs --tail=200 arvio-cloud
```

For existing installations, **back up the database** and test migration startup against a database copy before relying on automated upgrades. Never rename or edit an already recorded migration without an intentional migration-history procedure: the runner enforces checksums.

## Build and distribute the Android app

Private Android APKs are signed separately from official ARVIO builds. They use their own application identity so they can coexist with the official client, but keeping the **same signing key** across *your* releases is mandatory for in-place upgrades.

### Build a signed release

From the repository root:

```bash
cp secrets.defaults.properties secrets.properties
cp keystore.properties.template keystore.properties
```

Edit the local files with your real credentials and signing keystore settings. In particular, configure the **new self-hosted paths** rather than copying outdated hosted defaults:

```properties
NETLIFY_BACKEND_URL=https://arvio.example.net/api/cloud
ARVIO_AUTH_PORTAL_URL=https://arvio.example.net/portal
PRIVATE_UPDATE_MANIFEST_URL=https://arvio.example.net/updates/latest.json
```

Ensure `APP_ANON_KEY` matches the private deployment. **Never commit** `secrets.properties`, `keystore.properties`, or your `.jks` keystore.

```bash
./gradlew :app:assembleSideloadRelease
```

The expected APK is:

```text
app/build/outputs/apk/sideload/release/app-sideload-release.apk
```

For test builds:

```bash
./gradlew :app:assembleSideloadDebug
```

You can install a new build over an existing private build (with unchanged package/signing identity and a non-decreasing version code) using:

```bash
adb install -r app/build/outputs/apk/sideload/release/app-sideload-release.apk
```

### Publish through the admin portal

The repository includes `private-cloud-updates/prepare_admin_upload.py`, which prepares an attestation for a signed APK using your **Ed25519 private attestation key**. You then upload the APK and its attestation JSON through:

```text
https://arvio.example.net/portal/admin
```

It also includes an interactive `./build_android_release` helper and `private-cloud-updates/publish_release.py` for a local publishing workflow. Inspect the helper's options before use; it assumes your local `.env`, file paths, available SDK tools, and release storage are correctly configured. Always increment `versionCode` when publishing an upgrade.

After publishing, check:

```bash
curl -fsS https://arvio.example.net/updates/latest.json \
  | jq '{packageName,versionCode,versionName,apkUrl}'
```

**The manifest and APK URL must share the exact HTTPS hostname.** A client built against an old update hostname may need one manual upgrade following a hostname migration.

### Protect signing material

There are **two different key systems**:

1. The Android **APK signing keystore** identifies your installed application. Changing it prevents ordinary in-place updates.
2. The **Ed25519 release attestation key** signs metadata submitted to the admin release API. Only its public half is mounted in the API container.

Back up the APK signing keystore and its passwords securely. Keep the private attestation key off public servers and out of your Git repository.

## ARVIO Web build and translations

Build `web/private-cloud.Dockerfile` once with the `web/` build context. The private distribution flag is fixed in the image. No hostname, provider defaults or credentials are required as build arguments. Upgrade older installations by rebuilding Web once and moving old build arguments into the Web service environment.

At https://arvio.example.net:8443 the browser uses https://arvio.example.net:8443/portal/ for login and https://arvio.example.net:8443/api/cloud for synchronization. Both endpoints are available before the public configuration script arrives. Only the private build derives them automatically. The standalone local-profile build stays independent. Serve Web over HTTPS and allow only configured hostnames at the proxy.

| Web service runtime setting | Behavior when unset |
| --- | --- |
| `ARVIO_PUBLIC_ORIGIN` | Use the current browser origin including any port |
| `ARVIO_AUTH_PORTAL_URL` | Append `/portal` to the public origin |
| `ARVIO_PUBLIC_CLOUD_URL` | Append `/api/cloud` to the public origin |
| `YOUTUBE_DEFAULT_INVIDIOUS_URL` | No Invidious default |
| `YOUTUBE_DEFAULT_SPONSORBLOCK_URL` | No SponsorBlock default |

Leave the first three blank for the standard reverse proxy layout. The two endpoint overrides accept HTTPS base paths and take precedence over the common origin. Custom hosts must also support the correct redirects and cross-origin policy. YouTube defaults and the common origin accept only HTTPS origins. Never include credentials, query strings or fragments. Invalid overrides are ignored. Existing profile settings, including explicit disables, take precedence.

The public script at `/api/selfhost-config` must reach Next.js without proxy caching. Recreate the Web container with updated environment values and reload the page after changing them. Legacy runtime names `NEXT_PUBLIC_ARVIO_AUTH_PORTAL_URL`, `NEXT_PUBLIC_ARVIO_PRIVATE_CLOUD_URL`, `NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL` and `NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL` remain fallbacks for empty or missing corresponding values. Clear both names to remove a default.

Keep `ARVIO_PRIVATE_CLOUD_ENABLED=true` and `ARVIO_PRIVATE_CLOUD_URL=http://arvio-cloud:3000` on the Web server for the internal authentication proxy. The internal URL is never used as a public default. Keep the existing host and origin settings on the portal and cloud services.

The builder uses **prebuilt translations**. If you see:

```text
Prebuilt UI phrases are stale. Generate translations from the full repository before packaging.
```

Regenerate assets from the full source checkout (the generator reads Android resources), and commit the generated translation changes with the corresponding UI change:

```bash
cd web
npm ci
node scripts/generate-translations.mjs
node scripts/validate-prebuilt-translations.mjs
cd ..
docker compose build arvio-web
```

Do not bypass translation validation merely to get a green build; stale assets can hide new strings and cause language inconsistencies.

Supported SIMKL/WeTrakR Web sessions are stored in the paths configured by `SIMKL_SESSION_DIR` and `WETRAKR_SESSION_DIR`. Keep the matching volumes when recreating the Web container.

## Operations

### Upgrade the server

1. Back up PostgreSQL, encryption keys, provider/session data, and published APKs.
2. Review changed migrations, environment settings, and Compose files.
3. Pull the new revision and rebuild the affected images.
4. Start/restart services and inspect Private Cloud migration logs.
5. Smoke-test browser authentication, profile synchronization, TV pairing, update manifest, and one representative playback source.

```bash
git pull --ff-only
docker compose --env-file .env up -d --build
docker compose ps
```

Use a specific Git tag/commit in production where reproducibility matters. For image-backed deployments, keep a record of the built image versions.

### Backups and restore

Back up at least:

- PostgreSQL (`arvio_cloud` database and relevant roles).
- `.env` / secret-manager values, especially the **blob and credential encryption keys**.
- Web SIMKL/WeTrakR session volumes if those integrations are enabled.
- `private-cloud-updates/releases/` or your configured `ARVIO_RELEASES_DIR`.
- The Android APK signing keystore/passwords and release attestation private key (securely, separately from public backups).

A database dump alone is **not** a complete recoverable backup when encrypted records depend on missing keys. Test restore procedures on a separate instance. Do not include sensitive keys or tokens in support bundles or public issues.

### Basic operational commands

```bash
docker compose ps
docker compose logs -f --tail=100 arvio-cloud
docker compose logs -f --tail=100 arvio-portal
docker compose logs -f --tail=100 arvio-web
```

For a full reset, remember that removing Compose volumes **deletes application data**. Avoid `docker compose down -v` unless intentionally destroying the installation and after confirming verified backups.

## Troubleshooting

| Symptom | First checks |
| --- | --- |
| `/portal` returns 404 | Use `/portal/` and add an edge redirect; confirm the proxy strips `/portal` upstream |
| `/api/cloud/*` returns Next.js HTML/404 | Route `/api/cloud/` to Private Cloud *before* the generic Web `/api/*` route; check prefix rewriting |
| Portal login works, SSO fails | Check Keycloak issuer, client secret, exact `/portal/oidc/callback`, forwarded HTTPS headers, and allowed redirects |
| Admin page inaccessible | Verify Pomerium policies, API-side admin group/email authorization, and portal/account return URLs |
| Migration fails during startup | Check `ARVIO_DATABASE_URL`, PostgreSQL reachability, SQL ordering/checksums, and DB privileges |
| Update server unhealthy | The checked-in NGINX listens on `8080`; align Compose `expose`, health check, and reverse-proxy target |
| APK update says *must be hosted over HTTPS on the manifest host* | `apkUrl` host differs from the manifest host; republish metadata or manually upgrade older clients once |
| APK refused as wrong signature | Rebuild with the original private keystore; never replace the release signing identity mid-upgrade |
| Web build says prebuilt translations are stale | Regenerate translations from the complete repository before packaging |
| Profile/tracker state does not restore | Confirm same Private Cloud account/profile, encryption keys, configured client backend URLs, and supported integration credentials |
| Proxy blocks large APK upload | Check reverse-proxy request-size limits, timeouts, admin route policies, and API upload limits |

When opening an issue, include the repository commit, the service/client version, expected/actual behavior, minimal reproduction steps, and **redacted** logs. Do not post login tokens, database DSNs, private URLs, `.env` files, playlist credentials, or signing keys.

## Security and privacy

This project is intended for self-hosting, including setups exposed to the internet. **You are the operator and data custodian.** At a minimum:

- Terminate public traffic with trusted HTTPS; keep PostgreSQL and application container ports private.
- Use a strong account-auth secret and independent encryption keys. Retain offline backups.
- Protect administrative APIs with backend authorization; add reverse-proxy auth/policy where appropriate.
- Keep the updates endpoint read-only and publicly accessible to update clients; keep release upload routes admin-only.
- Disable public registrations when no longer needed, and keep dependencies/images patched.
- Avoid enabling `ALLOW_PRIVATE_PROXY` unless necessary and reviewed for network-access/SSRF exposure.
- Limit access to container logs, backups, release keystores, and provider credentials.
- Review third-party integrations and the data they exchange before enabling them.

## Upstream, licensing, and contributions

**ARVIO Private Cloud** builds upon [ProdigyV21/ARVIO](https://github.com/ProdigyV21/ARVIO). Credit and thanks belong to the upstream ARVIO contributors for the underlying application.

The project carries the [Apache License 2.0](LICENSE). Dependencies may carry their own licenses; for example, Mediabunny is distributed under **MPL 2.0**. Retain required copyright notices and comply with applicable source-availability obligations when redistributing modified third-party components. Consult the repository's licensing files and the relevant dependency licenses before building distributable images.

See the [fork attribution](NOTICE) and [container licensing inventory](distribution/licensing/README.md) for the pinned upstream revision, changed files, dependency metadata, assets and outstanding distribution checks.

Issues, documentation fixes, and pull requests are welcome. For significant changes, include the affected component, rationale, tests performed, and any migration or backward-compatibility impact. Please keep credentials and private deployment details out of pull requests and bug reports.

---

<div align="center">

**Own the cloud. Keep the ARVIO experience.**

[Back to top](#arvio-private-cloud) · [Upstream ARVIO](https://github.com/ProdigyV21/ARVIO)

</div>
