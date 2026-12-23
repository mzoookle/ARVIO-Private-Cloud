# Container licensing inventory

This is a source review of the three server builds at [921e83d](https://github.com/mzoookle/ARVIO-Private-Cloud/commit/921e83dce4a7d8250c4c2958ecb07ed471aa8e68). Public image distribution still needs review of the built artifacts. Android, APKs, the Android toolchain, the hosted marketing site and external PostgreSQL and update services are outside this inventory.

## Upstream attribution

[ARVIO](https://github.com/ProdigyV21/ARVIO/tree/2ae6e03c09c5a6072ad8ffa15889f8bd84e8701b) · Copyright 2024 ARVIO · [Apache License 2.0](../../LICENSE)

ARVIO Private Cloud is an independent fork. See the [fork NOTICE](../../NOTICE) and [upstream contributors](https://github.com/ProdigyV21/ARVIO/graphs/contributors). The [baseline](upstream.json) pins v2.6.1 by commit. Both upstream and fork copies of the root and web licenses match byte for byte. The upstream tree has no file named NOTICE or NOTICE.*. The fork supplies its own attribution. Dependencies can carry additional notices.

[Apache 2.0 §§4 and 6](https://www.apache.org/licenses/LICENSE-2.0) cover redistribution and trademarks. Give recipients the license, retain applicable original notices, identify modified files prominently and pass through applicable NOTICE attributions. The fork NOTICE and inventory supplement individual file notices. Review brand and asset permissions separately. Preserve [upstream copyright guidance](../../COPYRIGHT.md) and the [asset guidance](../../web/distribution-sources/runtime/ASSET-NOTICES.md).

## What changed

| Directory | Added | Modified | Deleted | Main changes |
| --- | ---: | ---: | ---: | --- |
| netlify-auth-site | 48 | 8 | 29 | PostgreSQL storage, encrypted sync, account and OIDC handlers, administrative portal and provider coordination |
| web | 156 | 173 | 13 | Private cloud routing, tracker sessions, Directfin, Invidious, SponsorBlock, parental controls and translations |

[Changes](changes.tsv) compares both complete directories, including tests and build inputs, directly against the upstream tree. A, M and D mean added, modified and deleted. Renames appear as deletion and addition. Review added files for copied material too. The 181 modified files include 86 JSON files. The added-file counts include 83 companion notices introduced in Phase 2.

## Modification notices

The check compares the pinned upstream commit to the chosen Git tree in both server build contexts. It examines all M entries independently of the generated report. Additions and deletions remain in the report for review. This does not detect copied upstream code in new or renamed files, cover Android or assess the final bundles.

| Format | Files | Treatment |
| --- | ---: | --- |
| Code, styles, HTML, documentation, Docker and environment files | 95 | Leading notice in the file's syntax. Keep any shebang, HTML doctype or CSS charset first. |
| Cloud and web package.json | 2 | Top-level arvioModificationNotice field |
| Translation JSON and web lockfile | 84 | A path-specific .license file beside each modified JSON file, including the manifest and phrase list alongside the web package lock |

Check [the rules](../../scripts/licensing/modifications.mjs) for exact templates. Preserve original attribution. New modified formats fail until reviewed. For a changed translation file, copy an adjacent companion and update its File line to the repository-relative JSON path. Keep companions with their data during regeneration and packaging. Review orphaned notices after upstream syncs.

The [REUSE companion convention](https://reuse.software/spec-3.3/) informs the naming. These modification notices alone do not establish REUSE or Apache compliance. The application validates exact phrase arrays, locale keys and dictionary hashes. Adding comments or reserved metadata to these resources can break validation. Review the companion approach under Apache §4(b) before public release. Preserve the notices in final distribution materials even when the build strips comments or omits source directories.

## Current image inputs

| Image | Build context and recipe | Runtime and copied material | Distribution work |
| --- | --- | --- | --- |
| arvio-cloud | netlify-auth-site · [private-cloud/Dockerfile](../../netlify-auth-site/private-cloud/Dockerfile) | node:22-alpine, production npm install, Netlify functions and private-cloud directory | Includes LICENSE, NOTICE and npm reports. Review missing and vendored notices, Node and Alpine |
| arvio-portal | netlify-auth-site · [Dockerfile](../../netlify-auth-site/Dockerfile) | nginx:stable-alpine, HTML, assets, Discord callback files, nginx config and entrypoint | Includes LICENSE and NOTICE. Review artwork, scripts, nginx and Alpine |
| arvio-web | [exported web context](../web.md) · [Dockerfile](../../web/Dockerfile) | Pinned Node 22.23.3 on Debian amd64, Next standalone, rebuilt codecs, source bundle | Inspect final notices, assets, runtime sources and codec relinking materials |

The checker verifies LICENSE and NOTICE in the cloud, portal and web contexts. Refresh the copies under netlify-auth-site/licenses and web after changes. Root Compose uses the local web recipe without redistribution materials.

## Evidence and gaps

- [Tree IDs](trees.tsv) cover both directories. [Input hashes](inputs.tsv) identify the recipes, manifests, locks and Compose file reviewed. [Assets](assets.tsv) records SHA-256 and byte counts for three portal images and 198 original web/public assets and 56 companion notices. Review the ARVIO marks, third-party logos, avatars, badges, scripts and metadata for provenance. Compare generated public assets and browser bundles separately after building.
- [npm inventory](npm.tsv) includes each non-dev lock path once per image, including optional binaries for multiple platforms. The cloud lock has 72 such entries and the web lock has 180. Portal has no npm install. These are candidates. Bundling, build-time dependencies, platform selection and Next.js tracing can all change what ships. Collect actual notices, transitive and vendored code and the final package inventory in each built image.
- NOASSERTION means missing license metadata in this lockfile. It says nothing about permission. The cloud gap is callsite 1.0.0. Web has 28 gaps including qrcode 1.5.4. Check exact-version archives, license files and source provenance for retained components. Confirm attribution for caniuse-lite if distributed.
- Review Mediabunny and its three codec packages (1.55.7, MPL-2.0 in the lock), embedded FFmpeg builds and native Sharp/libvips. Inspect actual binaries, configuration, license versions and applicable source, relinking and notice requirements. The distribution build reuses upstream codec and runtime source checks. Review the [packaging steps](../web.md) against the actual built image.
- The web lock excludes Telegram and its AES dependency. Keep the build output audit and inspect the source archive after each fork sync.
- The private web image derives public portal and cloud URLs from the browser origin and uses the existing self-host runtime configuration for public defaults. Keep credentials, deployment configuration and private keys out of source archives and image layers.

## Reproduce the inventory

Run from a checkout with Git and Node.js 22 or later. The script reads the pinned upstream Git object and the committed HEAD tree. By default it ignores uncommitted application edits and checks local reports against HEAD. The staged mode reads inputs and checks reports from the Git index. Neither mode requires installed application dependencies. A squash merge or shallow clone can omit the pinned upstream object. Fetch it once if needed.

```bash
git fetch --no-tags https://github.com/ProdigyV21/ARVIO.git refs/tags/v2.6.1
node scripts/licensing/inventory.mjs --check
```

For a pre-commit check, stage the changed sources and their notices first. The write step only updates the working copies of the reports. Inspect them before staging. For a patch that already contains staged reports, run just the last two commands.

```bash
node scripts/licensing/inventory.mjs --write --staged
git diff -- distribution/licensing
git add distribution/licensing/*.tsv
node scripts/licensing/inventory.mjs --check --staged
node --test scripts/licensing/modifications.test.mjs
```

After committing application changes locally, run the following to update reports and review the diff before publishing any release.

```bash
node scripts/licensing/inventory.mjs --write
node scripts/licensing/inventory.mjs --check
git diff -- distribution/licensing
```

On an upstream upgrade, verify the new release commit and review its licenses and NOTICE files before changing upstream.json. Revisit the scope if build contexts change. Update the narrative and review new gaps manually. The check verifies report freshness, baseline license evidence and source notice coverage. It does not decide license compatibility or authorize publication.
