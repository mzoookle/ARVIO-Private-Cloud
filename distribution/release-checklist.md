# First container release checklist

This checklist applies to the three Linux amd64 server images. It does not release Android, change package visibility, or deploy to production. Carry it forward for each upstream sync.

## 1. Review the exact source

- [ ] Confirm the intended commit is merged to the default branch and the upstream v2.6.1 baseline is still pinned.
- [ ] Review [licensing evidence](licensing/README.md), including changes.tsv, npm.tsv, assets.tsv and inputs.tsv. Run the inventory check against the committed tree.
- [ ] Review added/renamed source and translation companion notices. The inventory checks modified files in the two application contexts and verifies copies of LICENSE and NOTICE. It does not identify copied material in newly added files.
- [ ] Review the public asset list for permission to redistribute artwork, provider logos, badges and upstream branding. Resolve unknown provenance or remove/replace the asset before distribution. Apache 2.0 covers the licensed project code; see [sections 4 and 6](https://www.apache.org/licenses/LICENSE-2.0).
- [ ] Review source inputs and the Git history for deployed hostnames, provider tokens, API keys, database credentials, keystores and private release signing keys. No release should depend on a production .env, secrets.properties or credentials. Rotate any real secrets already exposed in Git. A filename allowlist or an image environment check cannot detect every hard-coded credential.
- [ ] Confirm application source, MPL codec sources, LGPL FFmpeg sources and relinking materials, native libraries, runtime sources, and individual dependency notices match the intended build. See [Web distribution](web.md).
- [ ] Review licenses and corresponding source obligations of the actual base layers, including Alpine, BusyBox, Node and nginx in Cloud/Portal. The app notices and OS package list are evidence inputs; the Cloud/Portal recipes do not currently assemble a complete base-image source distribution. Establish a compliant source delivery method for applicable packages before sharing images. Review all included codec and native components and any applicable regional patent restrictions separately. This checklist is an engineering review, not a legal certification.

## 2. Rehearse using GitHub's web UI

1. Go to **Actions → Release ARVIO containers → Run workflow**, choose the default branch.
2. Enter the version (for example `2.6.1-private.1`), choose **dry-run** and leave **latest** unchecked.
3. Confirm the source check, image builds, individual image smoke checks and new Compose smoke check pass. The last check uses disposable PostgreSQL, restores a logical backup into a separate database, and verifies probe files in both tracker session volumes after recreation. No existing deployment data is used. It is a same-version persistence and restore rehearsal, not a previous-version migration or proof of real account interoperability.
4. Download the **release-evidence** artifact from the run's summary before it expires (30 days). Verify release.json has the expected commit and version. Each image includes its index digest, environment names, user, labels, SPDX and SLSA statements, application notice archive and OS package inventory. Web also has its distribution file index. Review the evidence in a safe inspection directory and archive it with the release record.
5. Review actual package versions against applicable security advisories, including base OS and native dependencies. Resolve significant findings or document an explicit risk decision. The SBOM is suitable for input to a vulnerability scanner; this workflow does not certify zero vulnerabilities or detect every secret.
6. Check the source/provenance and license obligations using the actual evidence. SBOM and minimum-mode provenance are attached build metadata, not independently signed attestations. Dry-run digests are rehearsal digests; independently rebuilt publish candidates can differ.

## 3. First publication

Complete the distribution rights review before giving anyone else access. GitHub's container registry [defaults new packages to private visibility](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry). Use the initial private packages for an isolated operator-only test. Confirm the actual visibility and access settings for all three packages, particularly if names already exist. Private package distribution to other users still requires applicable licensing compliance.

- [ ] Confirm the selected commit has not changed and intended version is unused or matches an incomplete run of that commit.
- [ ] Repeat the same manual dispatch using **publish**, leaving latest unchecked for the first release.
- [ ] Verify all three version and SHA tags in the job summary. Retain the publish run's evidence artifact with those actual published digests. A dry run is insufficient evidence of publication.
- [ ] Pull each version on an isolated Linux amd64 test host. Compare registry index digests with the run summary. Follow [installation](install.md). Confirm image tags and labels and complete HTTPS route and browser/account tests.
- [ ] Test Keycloak ordinary and admin users, profile synchronization across two devices, Trakt, SIMKL and WeTrakR, Directfin/YouTube runtime URLs and existing sessions. Confirm existing private APK clients still use the correct hostname if applicable.
- [ ] Rehearse a real upgrade from a copy of the previous installation, then restore a separate pre-upgrade backup with its matching keys and previous images. Never test a destructive rollback on live data.

Release to intended users only after these checks. When ready, share the installer guide, exact commit and common verified version tag. Make each GHCR package public only if intended and licensing is resolved. Keep `latest` optional. For partial failures use the original run's retry as described in [releasing.md](releasing.md). No GitHub Release page or Git tag is created automatically.
