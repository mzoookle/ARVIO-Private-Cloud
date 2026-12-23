# Release ARVIO containers from GitHub

Use this after merging to the default branch. The [release workflow](../.github/workflows/release-containers.yml) runs only on manual dispatch. Pull requests run [verification](verification.md). Merging a PR or pushing a Git tag never publishes an image.

Complete the [first release checklist](release-checklist.md) before distributing the packages to users.

## First run

1. Merge the workflow and scripts into the default branch. In GitHub, open **Actions → Release ARVIO containers → Run workflow**. Select the default branch (main).
2. Enter a version such as `2.6.1-private.1`. A leading `v` is optional and removed. Use the format `MAJOR.MINOR.PATCH-private.NUMBER` with decimal components and no leading zeroes.
3. Choose **dry-run**, leave **latest** unchecked and click **Run workflow**. The run checks the source, builds Linux amd64 images and tests them locally on the runner. It has read-only repository permissions, skips GHCR login and cannot check package access or tag availability.
4. Review the run and [distribution evidence](licensing/README.md). When ready, open the form again on the same branch, check that the intended commit is still current, enter the same version and select **publish**. Each dispatch resolves its own commit. A publish run tests its own images before any upload.
5. Select **latest** only to move the floating tags. Open the job summary for the tested index digests and verified tags. A successful dry run creates no packages. A successful publish creates GHCR packages without creating a Git tag, GitHub Release page, APK or Android update.

## Output

For the example version on mzoookle/ARVIO-Private-Cloud, the versioned references are

- `ghcr.io/mzoookle/arvio-cloud:2.6.1-private.1`
- `ghcr.io/mzoookle/arvio-portal:2.6.1-private.1`
- `ghcr.io/mzoookle/arvio-web:2.6.1-private.1`

Each image also gets `sha-<full commit SHA>`. The owner comes from the workflow repository. One commit maps to one version. Use a new commit and increment the private number for a changed build. Use the reported index digest with `image@sha256:…` to pin a deployment.

The web image includes its selected source archive and notices. Inspect the source inputs before making the package public. Check visibility and repository access for **each** package in GitHub Packages. This workflow never changes visibility or deploys to a server.

After publishing, share the [package installation guide](install.md), the full workflow commit SHA and the common version tag with operators. Confirm all three packages are accessible to the intended users first.

## Permissions and checks

The publish job requests contents read and packages write. It authenticates to GHCR with the job's built-in GitHub token. The other jobs request contents read only. If an existing package denies access, check its **Manage Actions access** settings and grant this repository write access. Do not put registry passwords, deployment secrets or production .env files into the build context.

The workflow runs the Phase 6 source checks, then prepares the exact checkout for web. Each OCI index contains a Linux amd64 image, BuildKit SPDX SBOM and minimum-mode SLSA provenance. These are build metadata, without a separate cryptographic signing step. The release code checks attestation subjects, image labels and index digests. The smoke tests run against the local runnable manifests. The packaged Compose rehearsal starts a fresh stack, restores a database backup and checks session volume persistence. A downloadable release-evidence artifact contains SBOM/provenance statements, non-secret image configuration metadata, application notices and OS package inventories for the tested images. Uploads preserve the complete indexes, with no rebuild between tests and publication.

## Retry and rollback

The workflow serializes releases. It checks all three targets before uploading and verifies the revision tags first, then the version tags, then optional latest tags. It refuses conflicting version or SHA tags. Only this workflow enforces those checks. Restrict other registry writers. GHCR updates across packages are not atomic.

If a run fails partway, inspect the log, correct any access problem and use **Re-run failed jobs** on that run. Matching existing images are downloaded by digest and tested again. A mismatched version, commit, repository or missing attestation stops the run. The latest option additionally checks that the selected commit still heads the default branch before pushing. To add latest later, select publish again with the same version while that commit is current. To roll back a deployment, use the prior verified version or its index digests for all three services.

See [manual runs](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow), [GHCR access](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry) and [BuildKit attestations](https://docs.docker.com/build/metadata/attestations/).
