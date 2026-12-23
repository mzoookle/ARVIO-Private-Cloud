# ARVIO Private Cloud web distribution

Root Compose continues to use web/private-cloud.Dockerfile for local development. Use web/Dockerfile from the exported web context for the Linux amd64 distribution. The previous upstream Unraid manifest and workflow assumptions no longer apply to this fork.

## Rehearse a build

Run from the repository root with Node 22, Git with archive --mtime support, tar and Docker BuildKit. Review staged changes before exporting. The exporter reads the Git index with --staged and HEAD by default. It creates a fresh directory and includes a public archive of the selected web source. Review that archive for unintended private values before any publication. The compiler and runtime source downloads can require significant time and disk space.

```sh
node scripts/licensing/inventory.mjs --check --staged
work=$(mktemp -d)
node scripts/containers/web-context.mjs "$work/context" --staged
tar -tzf "$work/context/web/distribution-artifacts/arvio-source.tar.gz" | less
docker build --platform linux/amd64 --progress=plain -t localhost/arvio-web:distribution "$work/context/web"
sh scripts/containers/smoke-web.sh
```

For release automation use a clean checkout, omit --staged from both commands and verify sourceCommit matches the release commit. Build directly from the fresh export. The staged rehearsal records a tree ID and null commit. The export excludes deployment files, .env, Android, portal, cloud, old dependency archives and untracked files. The output web directory contains the Dockerfile, exact input archive and digest manifest. To rebuild from a downloaded archive, unpack it and restore the downloaded arvio-source.tar.gz and arvio-source.json under web/distribution-artifacts before building from web.

## Verify before publishing

- Review the browser links on the profile picker and About page. Serve /distribution-sources/ through the web service, including nested archives and notices. Avoid caching files across releases under the same URL.
- The distribution recipe rebuilds AC-3, DTS and AAC packages with the pinned MediaBunny and FFmpeg inputs. It collects runtime sources for Node, Debian and Sharp/libvips. Check the generated files.json, codec manifest, relinking material, native source downloads and npm notices in the final image. Investigate any missing rights or notices before publishing.
- Exercise representative media, tracker sync and OIDC behind the real HTTPS reverse proxy. Test the offline shell after refreshing an existing installation. The new root worker replaces the old worker on registration and activation. Close old tabs if an update is waiting.
- Telegram login, SDK, source discovery, provider UI and streaming are removed. Existing saved Telegram links remain blocked. This upgrade does not sign out remote sessions or erase browser storage. Android-only preferences remain compatible with cloud sync.
