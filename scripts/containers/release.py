"""Manual GHCR releases. Keep the tested OCI indexes, including attestations."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory

IMAGES = ("arvio-cloud", "arvio-portal", "arvio-web")
INDEX = "application/vnd.oci.image.index.v1+json"
PREFIX = "org.opencontainers.image."


def validate(version, mode, latest):
    number = r"(?:0|[1-9][0-9]*)"
    if len(version) > 128 or not re.fullmatch(rf"v?{number}\.{number}\.{number}-private\.{number}", version):
        raise ValueError("Expected a version like 2.6.1-private.1")
    if mode not in ("dry-run", "publish") or latest not in ("true", "false"):
        raise ValueError("Invalid release mode")
    if mode == "dry-run" and latest == "true":
        raise ValueError("Updating latest requires publish mode")
    return version.removeprefix("v")


def digest(data):
    return "sha256:" + hashlib.sha256(data).hexdigest()


def read_blob(root, descriptor):
    algorithm, value = descriptor["digest"].split(":")
    if algorithm != "sha256" or not re.fullmatch("[0-9a-f]{64}", value):
        raise ValueError("Invalid OCI digest")
    data = (root / "blobs" / algorithm / value).read_bytes()
    if digest(data) != descriptor["digest"] or len(data) != descriptor["size"]:
        raise ValueError("Corrupt OCI blob")
    return json.loads(data)


def inspect_layout(root, labels):
    # OCI layout index.json selects the one tagged multi-manifest image.
    entries = json.loads((root / "index.json").read_bytes())["manifests"]
    if len(entries) != 1 or entries[0]["mediaType"] != INDEX:
        raise ValueError("Expected one OCI image index with attestations")
    manifests = read_blob(root, entries[0])["manifests"]
    images = [m for m in manifests if m.get("platform", {}).get("os") == "linux"
              and m["platform"].get("architecture") == "amd64"]
    if len(images) != 1:
        raise ValueError("Expected one linux/amd64 image")
    image = images[0]
    config = read_blob(root, read_blob(root, image)["config"])
    actual = config["config"]["Labels"]
    if any(actual.get(PREFIX + k) != v for k, v in labels.items()):
        raise ValueError("Image belongs to a different source, release, or revision")
    predicates = set()
    for item in manifests:
        if item == image:
            continue
        annotations = item.get("annotations", {})
        if (annotations.get("vnd.docker.reference.type") != "attestation-manifest" or
                annotations.get("vnd.docker.reference.digest") != image["digest"]):
            raise ValueError("Unexpected manifest or unbound attestation")
        attestation = read_blob(root, item)
        # Newer BuildKit also writes an OCI artifact subject descriptor.
        if "subject" in attestation and attestation["subject"].get("digest") != image["digest"]:
            raise ValueError("OCI attestation manifest subject mismatch")
        for layer in attestation["layers"]:
            if layer["mediaType"] != "application/vnd.in-toto+json":
                raise ValueError("Unexpected attestation layer")
            statement = read_blob(root, layer)
            subjects = statement.get("subject") or []
            digests = [s.get("digest", {}).get("sha256") for s in subjects]
            if image["digest"][7:] not in digests:
                # Include digests and predicate type, but never dump the attestation.
                observed = ["sha256:" + d for d in digests
                            if isinstance(d, str) and re.fullmatch("[0-9a-f]{64}", d)]
                raise ValueError(
                    f"Attestation subject mismatch for {labels['title']} "
                    f"({statement.get('predicateType')!r}): expected {image['digest']}; "
                    f"found {', '.join(observed) or 'no SHA-256 subjects'}"
                )
            if not statement.get("predicate"):
                raise ValueError("Empty attestation")
            predicates.add(statement["predicateType"])
    if "https://spdx.dev/Document" not in predicates or not predicates.intersection({
            "https://slsa.dev/provenance/v0.2", "https://slsa.dev/provenance/v1"}):
        raise ValueError("Missing SPDX SBOM or SLSA provenance")
    return entries[0]["digest"]


def run(*args, **options):
    subprocess.run(args, check=True, **options)


def remote(ref):
    result = subprocess.run(["skopeo", "inspect", "--raw", "docker://" + ref], capture_output=True)
    if result.returncode == 0:
        return digest(result.stdout)
    error = result.stderr.decode(errors="replace")
    if re.search(r"\b(manifest unknown|name unknown|manifest_unknown|name_unknown)\b", error, re.I):
        return None
    raise RuntimeError(error)


def copy(source, target):
    run("skopeo", "copy", "--all", "--preserve-digests", "--retry-times", "3", source, target)


class Release:
    def __init__(self, version):
        self.version = version
        self.sha = os.environ["GITHUB_SHA"]
        repo = os.environ["GITHUB_REPOSITORY"]
        self.registry = "ghcr.io/" + repo.split("/")[0].lower()
        self.source = "https://github.com/" + repo
        self.root = Path(os.environ["RUNNER_TEMP"]) / "arvio-release"
        self.root.mkdir(exist_ok=True)
        self.tags = ("sha-" + self.sha, version)

    def labels(self, name):
        return dict(title=name, version=self.version, revision=self.sha, source=self.source)

    def ref(self, name, tag):
        return f"{self.registry}/{name}:{tag}"

    def local(self, name):
        return "oci:" + str(self.root / name)

    def existing(self, name):
        found = {remote(self.ref(name, tag)) for tag in self.tags} - {None}
        if len(found) > 1:
            raise ValueError("Version and revision tags disagree for " + name)
        return next(iter(found), None)

    def check(self, name):
        return inspect_layout(self.root / name, self.labels(name))

    def restore(self):
        for name in IMAGES:
            previous = self.existing(name)
            if previous:
                copy(f"docker://{self.registry}/{name}@{previous}", self.local(name))
                if self.check(name) != previous:
                    raise ValueError("Restored digest mismatch for " + name)

    def build(self, name):
        if name == "arvio-web":
            work = self.root / "context"
            run("node", "scripts/containers/web-context.mjs", work)
            context = work / "web"
            source = json.loads((context / "distribution-artifacts/arvio-source.json").read_bytes())
            if source["sourceCommit"] != self.sha:
                raise ValueError("Wrong source archive")
            recipe = context / "Dockerfile"
        else:
            context = Path("netlify-auth-site")
            recipe = context / ("private-cloud/Dockerfile" if name == "arvio-cloud" else "Dockerfile")
        labels = [arg for key, value in self.labels(name).items()
                  for arg in ("--label", PREFIX + key + "=" + value)]
        # BuildKit derives in-toto subjects from the export image name. An
        # unnamed OCI layout can have attestations with no image digest subject.
        # This is local export metadata; it does not push or log in to GHCR.
        output = f"type=oci,tar=false,name={self.ref(name, self.version)},dest={self.root / name}"
        run("docker", "buildx", "build", "--platform", "linux/amd64", "--progress=plain",
            "--provenance=mode=min", "--sbom=true", *labels,
            "--annotation", "index:" + PREFIX + "source=" + self.source,
            "--output", output, "-f", recipe, context)

    def test(self):
        (self.root / "tested.json").unlink(missing_ok=True)
        tested = {}
        for name in IMAGES:
            if not (self.root / name).exists():
                self.build(name)
            tested[name] = self.check(name)
            # Import the runnable manifest only. Keep the full index for GHCR.
            run("skopeo", "copy", self.local(name), "docker-daemon:localhost/" + name + ":candidate")
        run("sh", "scripts/containers/smoke-cloud-portal.sh", "localhost/arvio-cloud:candidate",
            "localhost/arvio-portal:candidate")
        run("sh", "scripts/containers/smoke-web.sh", "localhost/arvio-web:candidate")
        run("python3", "scripts/containers/smoke-compose.py",
            *["localhost/" + name + ":candidate" for name in IMAGES])
        self.write_evidence(tested)
        self.collect_notices()
        (self.root / "tested.json").write_text(json.dumps(tested))
        self.summary("Smoke tests passed", tested, ())

    def write_evidence(self, tested):
        directory = self.root / "evidence"
        directory.mkdir(exist_ok=True)
        (directory / "release.json").write_text(json.dumps({
            "version": self.version, "commit": self.sha, "indexes": tested
        }, indent=2))
        for name in IMAGES:
            root = self.root / name
            entries = json.loads((root / "index.json").read_bytes())["manifests"]
            manifests = read_blob(root, entries[0])["manifests"]
            for item in manifests:
                manifest = read_blob(root, item)
                if (
                    item.get("platform", {}).get("os") == "linux" and
                    item.get("platform", {}).get("architecture") == "amd64"
                ):
                    config = read_blob(root, manifest["config"])["config"]
                    keys = [entry.split("=", 1)[0] for entry in config.get("Env", [])]
                    forbidden = [key for key in keys if re.search(
                        r"SECRET|PASSWORD|(?:API|ANON|ENCRYPTION)_KEY|DATABASE_URL|TOKEN", key, re.I)]
                    if forbidden:
                        raise ValueError("Sensitive image environment names: " + ", ".join(forbidden))
                    (directory / (name + "-config.json")).write_text(json.dumps({
                        "envNames": keys, "user": config.get("User"),
                        "labels": config["Labels"], "manifestDigest": item["digest"]
                    }, indent=2))
                    continue
                for layer in manifest["layers"]:
                    statement = read_blob(root, layer)
                    # Digest in filename preserves every statement if the exporter emits several.
                    (directory / (name + "-" + layer["digest"][7:] + ".json")).write_text(
                        json.dumps(statement, indent=2))

    def collect_notices(self):
        directory = self.root / "evidence"
        for name in IMAGES:
            image = "localhost/" + name + ":candidate"
            with (directory / (name + "-notices.tar.gz")).open("wb") as output:
                run("docker", "run", "--rm", "--network", "none", "--entrypoint", "tar",
                    image, "-czf", "-", "-C", "/app", "licenses", stdout=output)
            with (directory / (name + "-os-packages.txt")).open("wb") as output:
                run("docker", "run", "--rm", "--network", "none", "--entrypoint", "sh",
                    image, "-ec", "if command -v apk >/dev/null; then apk info -vv; "
                    "else dpkg-query -W; fi", stdout=output)
        with (directory / "arvio-web-distribution-files.json").open("wb") as output:
            run("docker", "run", "--rm", "--network", "none", "--entrypoint", "cat",
                "localhost/arvio-web:candidate", "/app/public/distribution-sources/files.json",
                stdout=output)

    def publish(self):
        tested = json.loads((self.root / "tested.json").read_bytes())
        for name in IMAGES:
            if self.check(name) != tested[name] or self.existing(name) not in (None, tested[name]):
                raise ValueError("Refusing to replace a different release for " + name)
        tags = self.tags
        if os.environ["LATEST"] == "true":
            tip = subprocess.check_output(["gh", "api", "repos/{owner}/{repo}/commits/" +
                                           os.environ["DEFAULT_BRANCH"], "--jq", ".sha"], text=True).strip()
            if tip != self.sha:
                raise ValueError("Default branch advanced. Start a new release before updating latest.")
            tags += ("latest",)
        # Complete and verify all three tags at each level before advancing.
        for tag in tags:
            for name in IMAGES:
                ref = self.ref(name, tag)
                current = remote(ref)
                if current == tested[name]:
                    continue
                if current and tag != "latest":
                    raise ValueError("Tag changed during release: " + ref)
                copy(self.local(name), "docker://" + ref)
                if remote(ref) != tested[name]:
                    raise ValueError("Remote digest mismatch: " + ref)
            self.summary("Verified " + tag, tested, (tag,))

    def summary(self, title, tested, tags):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
            print(f"### {title} · {self.version}\n", file=out)
            for name, value in tested.items():
                target = self.ref(name, tags[0]) if tags else name
                print(f"- `{target}` — `{value}`", file=out)
            print(file=out)


def main(task):
    env = os.environ
    version = validate(env["VERSION"], env["MODE"], env["LATEST"])
    if task == "validate":
        print("version=" + version)
        return
    if (env["GITHUB_EVENT_NAME"] != "workflow_dispatch" or
            env["GITHUB_REF"] != "refs/heads/" + env["DEFAULT_BRANCH"] or
            subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip() != env["GITHUB_SHA"]):
        raise ValueError("Expected a manual run at the selected default-branch commit")
    release = Release(version)
    if task == "test":
        release.test()
        return
    if task not in ("restore", "publish") or env["MODE"] != "publish":
        raise ValueError("Publishing is disabled")
    with TemporaryDirectory() as directory:
        env["REGISTRY_AUTH_FILE"] = str(Path(directory) / "auth.json")
        run("skopeo", "login", "--authfile", env["REGISTRY_AUTH_FILE"], "--username", env["GITHUB_ACTOR"], "--password-stdin",
            "ghcr.io", input=env["GH_TOKEN"].encode())
        if task == "restore":
            release.restore()
        else:
            release.publish()


if __name__ == "__main__":
    main(sys.argv[1])
