# Install ARVIO Private Cloud from GHCR

This guide uses Linux amd64, Docker Engine with Compose v2 supporting `up --wait`, PostgreSQL 17 and an existing HTTPS reverse proxy. The three application images need no local build, Node installation or Android toolchain. Confirm the [publish run](releasing.md) succeeded for all three packages before starting. A dry run produces no downloadable images.

**Already running ARVIO?** Start with [switching from a local build](#switching-from-a-local-build). Keep your existing secrets.

## New installation

1. Create a dedicated directory. Download [compose.ghcr.yaml](../compose.ghcr.yaml) and [.env.example](../.env.example) from the same commit as the published images. For a public repository you can use the following commands with the full commit ID from Actions. The release version is an image tag. It may have no corresponding Git tag.

   ```sh
   mkdir arvio && cd arvio
   umask 077
   revision=REPLACE_WITH_FULL_COMMIT_SHA
   base="https://raw.githubusercontent.com/mzoookle/ARVIO-Private-Cloud/$revision"
   curl -fsSLo compose.ghcr.yaml "$base/compose.ghcr.yaml"
   curl -fsSLo .env.example "$base/.env.example"
   cp -n .env.example .env
   ```

2. Edit `.env`. Keep it outside version control and restrict it to the operator. Check for exported shell variables overriding the file.

   | Setting | Value |
   | --- | --- |
   | ARVIO_IMAGE_TAG | One published version such as `2.6.1-private.1` (example only, omit the leading v), or `sha-` followed by the full published commit ID. Avoid `latest` for repeatable deployments. |
   | HOST_NAME | Your public DNS name, for example `arvio.example.net`. Leave PROTOCOL at https. |
   | POSTGRES_PASSWORD | Generate with `openssl rand -hex 32`. |
   | ARVIO_DATABASE_URL | `postgresql://arvio:YOUR_HEX_PASSWORD@db:5432/arvio_cloud` using the same password. |
   | ARVIO_AUTH_SECRET, ARVIO_BLOB_ENCRYPTION_KEY, APP_ANON_KEY | Run `openssl rand -hex 32` separately for each. Share the app key with any privately built clients. |
   | ARVIO_CREDENTIAL_ENCRYPTION_KEY | Run `openssl rand -base64 32` once. Preserve the padding. |
   | TMDB_API_KEY | Supply your TMDB key. Configure other provider credentials for the integrations you use. |

   Back up these values securely. Losing encryption keys can make existing data unreadable. Leave public URL overrides empty for browser-derived endpoints. Set YouTube service defaults only when needed. No outbound mail provider is required for OIDC.

3. Configure enrollment before exposing the site. For Keycloak, restrict access to your intended users, keep public signup disabled, enable `ARVIO_OIDC_ENABLED=true` and set the issuer, client ID and secret. Register `https://arvio.example.net/portal/oidc/callback` with your real hostname. Include a groups claim matching `ARVIO_OIDC_ADMIN_GROUP` for administrators. See the [configuration reference](../README.md#configuration-reference).

4. Choose one proxy layout below. Run the corresponding shell function definition in your deployment directory and use it for **every** command, including after reconnecting. The base stack publishes no host ports.

   For an existing proxy with access to the application network, use service DNS.

   ```sh
   arvio_compose() { docker compose --env-file .env -f compose.ghcr.yaml "$@"; }
   ```

   For a proxy running directly on the Docker host, download [compose.loopback.yaml](../compose.loopback.yaml) alongside the base file and use this definition instead.

   ```sh
   curl -fsSLo compose.loopback.yaml "$base/compose.loopback.yaml"
   arvio_compose() { docker compose --env-file .env -f compose.ghcr.yaml -f compose.loopback.yaml "$@"; }
   ```

   | HTTPS request | Service DNS | Host proxy | Action |
   | --- | --- | --- | --- |
   | /portal | | | Redirect to /portal/ |
   | /portal/* | arvio-portal:8080 | 127.0.0.1:8080 | Strip /portal |
   | /api/cloud and /api/cloud/* | arvio-cloud:3000 | 127.0.0.1:3001 | Strip /api/cloud |
   | Everything else including other /api/* routes | arvio-web:3000 | 127.0.0.1:3000 | Preserve path |

   Route specific prefixes first. Preserve query strings and the original Host, set the forwarded scheme to https and sanitize forwarded client addresses. Trust only your proxy addresses in `ARVIO_TRUSTED_PROXY_CIDRS`. Apply your admin policy to the portal admin UI and admin API routes. Keep backend authorization enabled. Bypass caching for `/api/selfhost-config` and `/portal/portal-config.js`. Keep PostgreSQL private.

5. Public images can be pulled anonymously. For private packages, use [GitHub registry authentication](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry) with read access to all three images. Run `docker login ghcr.io -u YOUR_USERNAME` and enter a classic token with read:packages at the prompt. Keep the token out of the application environment.

   ```sh
   arvio_compose config -q &&
   arvio_compose config --images &&
   arvio_compose pull &&
   arvio_compose up -d --no-build --pull never --wait --wait-timeout 240
   arvio_compose ps
   ```

   Expect PostgreSQL and three GHCR images with the same application tag. On failure inspect `arvio_compose logs --tail=100 db arvio-cloud arvio-portal arvio-web` locally. Redact credentials before sharing logs. Avoid printing the full rendered configuration.

## Acceptance checks

Replace the example hostname. Run from a client allowed through your proxy.

```sh
origin=https://arvio.example.net
for path in /version.json /api/selfhost-config /portal/portal-config.js /api/cloud/health; do
  curl -fsS -o /dev/null -w "$path %{http_code} %{content_type}\\n" "$origin$path"
done
```

Expect 200 responses with JSON or JavaScript content, without redirects to login pages. Test a fresh browser sign-in, ordinary user denial of admin access, administrator access, profile sync on a second device and existing Trakt, SIMKL and WeTrakR connections. Reload and confirm saved settings survive.

## Switching from a local build

- Keep the original directory and Compose project name. Check `docker compose ls` and the existing mounts with `docker inspect db arvio-web --format '{{json .Mounts}}'`. If previously set, keep the same `-p PROJECT` in your function. A different [project name](https://docs.docker.com/compose/how-tos/project-name/) can select empty volumes. Fixed container names also prevent two copies on one Docker daemon.
- Keep the original `.env`, database URL, keys, provider settings and proxy network configuration. Add only `ARVIO_IMAGE_TAG` for the new version. Use the standalone package file in place of the build file. Preserve any custom overlays explicitly. For a remote database, back up and restore the actual target. This example stack still starts its bundled database.
- For optional private APK hosting, keep `-f compose.android.yaml` after the base file, the original release directory, public attestation key, certificate settings and `private-cloud-updates/nginx.conf`. Preserve /updates/ when routing to arvio-update-srv:8080 over the service network. The loopback overlay exposes only the three applications. No Android binaries are distributed here.
- On Incus, use the three image references from `config --images` in the existing service definitions. Retain your network aliases, environment, storage mappings and proxy routes. The Docker commands below apply only to Compose-managed resources.
- Follow the upgrade sequence below. For the backup use your current source Compose command and overlays. Keep the old local images and source configuration for rollback. Switch to the new function only for package operations.

## Upgrade and backup

1. Record the current commit, image IDs (`arvio_compose images`), version, Compose files, overlays and environment in secure storage. Keep the previous images available. Review migrations and compare new deployment files against your copies. Keep PostgreSQL major upgrades separate.
2. With the candidate tag and files, check `arvio_compose config -q` and `arvio_compose config --images`. Run `arvio_compose pull arvio-cloud arvio-portal arvio-web` before downtime. If any pull fails, stop here. Keep the current database image locally.
3. Block incoming writes and stop application services using the current configuration. In a shell with the original project selected, run each step and stop on any error. The backup directory must be outside the checkout.

   ```sh
   umask 077
   backup=$(mktemp -d "$HOME/arvio-backup.XXXXXXXX") || exit 1
   echo "$backup"
   arvio_compose stop arvio-web arvio-portal arvio-cloud
   arvio_compose exec -T db pg_dump -U arvio -d arvio_cloud -Fc > "$backup/cloud.dump"
   arvio_compose exec -T db pg_restore --list < "$backup/cloud.dump" > "$backup/contents.txt"
   docker cp -a arvio-web:/app/.data/simkl-sessions "$backup/simkl-sessions"
   docker cp -a arvio-web:/app/.data/wetrakr-sessions "$backup/wetrakr-sessions"
   ```

   Use an operator with permission to preserve numeric ownership or snapshot the corresponding volumes directly. Protect these session files like passwords. Save any private update store separately. Verify a restore on an isolated host before relying on the backup. A readable archive listing alone cannot verify the data.
4. With the candidate configuration run `arvio_compose up -d --no-build --pull never --wait --wait-timeout 240`. Cloud runs migrations on startup. Check service health and repeat acceptance checks before reopening traffic. Never use `down -v` during an upgrade or rollback.

## Rollback

Keep traffic paused. Save logs and snapshot the failed state. Restoring an earlier snapshot loses later writes.

- **Compatible schema and session data** — Restore the previous files, tag, environment and project name. Run the previous Compose command with `up -d --no-build --pull never --wait`. On the first switch this means using the original source file and retained local images.
- **Incompatible or uncertain migrations** — Leave the original volumes intact. Restore the matching pre-upgrade data and keys on a clean, isolated Docker host with the previous images loaded and previous configuration selected. Use an empty PostgreSQL 17 volume and fresh session volumes. For the bundled database run the following with the restored backup directory in `$backup`. Stop if any command fails.

  ```sh
  arvio_compose up -d --pull never --wait db
  arvio_compose exec -T db pg_restore --exit-on-error --single-transaction -U arvio -d arvio_cloud < "$backup/cloud.dump"
  arvio_compose create --no-build --pull never arvio-web
  docker cp -a "$backup/simkl-sessions/." arvio-web:/app/.data/simkl-sessions/
  docker cp -a "$backup/wetrakr-sessions/." arvio-web:/app/.data/wetrakr-sessions/
  arvio_compose up -d --no-build --pull never --wait --wait-timeout 240
  ```

  Check session directory ownership and web write access. Complete the acceptance checks before switching the proxy. For external PostgreSQL use the provider's restore procedure and verify the restored DSN before starting Cloud.
