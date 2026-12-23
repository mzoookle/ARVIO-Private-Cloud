# Verify the cloud and portal images

Build from the repository root. Both recipes use the netlify-auth-site context. The default stack skips APK hosting. Existing private update installations need the [optional Compose file](../compose.android.yaml) enabled before their next deployment. On Linux add `COMPOSE_FILE=compose.yaml:compose.android.yaml` to .env, or explicitly pass both files in order. Retain your existing release directory, certificate pin and attestation keys.

```sh
docker build -t localhost/arvio-cloud -f netlify-auth-site/private-cloud/Dockerfile netlify-auth-site
docker build -t localhost/arvio-portal -f netlify-auth-site/Dockerfile netlify-auth-site
sh scripts/containers/smoke-cloud-portal.sh
```

The smoke test needs Docker, OpenSSL and access to the postgres:17-alpine image. It creates an isolated network with temporary PostgreSQL data, checks both images as non-root users and removes its containers and network on exit. Supply cloud and portal image references as arguments to test other local tags. No host ports, existing database, .env or APKs are used.

## Runtime

- Cloud listens on port 3000. Startup applies migrations before serving /health. The endpoint reports HTTP availability. Monitor database connectivity separately.
- Portal listens on 8080 and needs writable /tmp. Its public configuration contains APP_ANON_KEY, ARVIO_WEB_ORIGIN, ARVIO_AUTH_PORTAL_ORIGIN, ARVIO_OIDC_ENABLED and the two route prefixes. The anon key is visible to browsers. Keep OIDC secrets, signing keys and database credentials out of this image.
- The authenticated release listing reports configured=false without ARVIO_RELEASE_BASE_URL. The dashboard hides uploads and continues loading device inventory. The optional overlay restores the shared storage, public key and update server. For Incus, keep your current release environment and mounts if hosting updates.
- Verify account login, SSO, account security, device inventory and cross-device sync behind the actual reverse proxy before rollout. Check /updates/latest.json separately if hosting updates.

## Distribution checks

Both images include /app/licenses/LICENSE and /app/licenses/NOTICE. The portal serves these through /portal/licenses/LICENSE and /portal/licenses/NOTICE. Refresh both copies from the repository root when attribution changes. The staged inventory check enforces byte equality.

Cloud collects npm.json, npm-notices.txt and npm-review.json under /app/licenses from the installed production dependencies. Inspect the review file with the following command.

```sh
docker run --rm --network none --entrypoint cat localhost/arvio-cloud /app/licenses/npm-review.json
```

The build fails on unresolved cloud notices. Two version-specific README grants are checked for pg-types and pgpass. The final review array should be empty. The report does not inspect every bundled source file. Resolve missing texts, inspect vendored code, review artwork and inventory base image components before public distribution. The Apache label describes the fork. The base recipes pin multi-platform manifests. Recheck digests and rerun the image tests when updating them.
