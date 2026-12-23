# Verify private cloud containers

[Verify private cloud containers](../.github/workflows/verify-containers.yml) runs on relevant pull requests and supports manual dispatch once present on the default branch. It requests read access to repository contents. All images stay on disposable runners. It uses test configuration without registry login, deployment credentials, Android artifacts, host networking or publishing steps.

The [manual release workflow](releasing.md) also calls the checks job. It skips the two verification image jobs and builds the release images once with their SBOMs and provenance.

1. The checks job fetches the upstream v2.6.1 tag, confirms its commit, verifies the inventory and checks both Compose configurations. It installs test dependencies and runs the cloud, portal and web suites including the browser navigation tests.
2. The cloud-portal job builds both images. The cloud build loads every private route with its production dependencies. Smoke tests use temporary PostgreSQL and an isolated Docker network.
3. The web job exports the checked-out commit in a fresh workspace, builds the full Linux amd64 distribution and verifies the running image, source hashes and supplemental notices.

For a pull request the exported commit is the merge revision being tested. No packages are pushed. The two build jobs run in parallel after checks pass. The web build downloads and compiles codec inputs and collects native sources, so expect substantial network, time and storage use. Check the failing stage and runner disk usage before retrying a failed build.

For local patch review, stage the patch and run the following from the repository root.

```sh
node scripts/licensing/inventory.mjs --check --staged
python3 -m unittest discover -s scripts/containers -p "test_*.py"
docker build -t localhost/arvio-cloud -f netlify-auth-site/private-cloud/Dockerfile netlify-auth-site
docker build -t localhost/arvio-portal -f netlify-auth-site/Dockerfile netlify-auth-site
sh scripts/containers/smoke-cloud-portal.sh
```

Repeat the [web distribution rehearsal](web.md) with a fresh context. The earlier context predates the supplemental notices. Local build network overrides belong on the docker build command. Review [licensing evidence](licensing/README.md) before enabling publication.
