import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import release as r


def fixture(root, labels, predicates=("https://spdx.dev/Document", "https://slsa.dev/provenance/v1"),
            env=(), subject="matching", artifact_subject=None):
    blobs = root / "blobs/sha256"
    blobs.mkdir(parents=True, exist_ok=True)

    def blob(data, media="application/vnd.oci.image.manifest.v1+json"):
        raw = json.dumps(data).encode()
        value = r.digest(raw)
        (blobs / value[7:]).write_bytes(raw)
        return dict(mediaType=media, size=len(raw), digest=value)

    def manifest(layers, labels, os_name, arch):
        config = blob(dict(os=os_name, architecture=arch, config=dict(Labels=labels, Env=list(env), User="node"),
                           rootfs=dict(type="layers", diff_ids=[l["digest"] for l in layers])),
                      "application/vnd.oci.image.config.v1+json")
        media = "application/vnd.oci.image.manifest.v1+json"
        image = blob(dict(schemaVersion=2, mediaType=media, config=config, layers=layers))
        image["platform"] = dict(os=os_name, architecture=arch)
        return image

    image = manifest([], {"org.opencontainers.image." + k: v for k, v in labels.items()}, "linux", "amd64")
    layers = []
    for predicate in predicates:
        subjects = [] if subject is None else [
            dict(name="pkg:docker/ghcr.io/example/arvio-cloud@2.6.1-private.1?platform=linux%2Famd64",
                 digest=dict(sha256=image["digest"][7:] if subject == "matching" else subject))]
        layer = blob(dict(subject=subjects,
                          predicateType=predicate, predicate={"test": True}),
                     "application/vnd.in-toto+json")
        layer["annotations"] = {"in-toto.io/predicate-type": predicate}
        layers.append(layer)
    evidence = manifest(layers, {}, "unknown", "unknown")
    if artifact_subject is not None:
        manifest_data = r.read_blob(root, evidence)
        manifest_data["artifactType"] = "application/vnd.docker.attestation.manifest.v1+json"
        manifest_data["subject"] = dict(image, digest=image["digest"] if artifact_subject == "matching"
                                        else artifact_subject)
        evidence = dict(blob(manifest_data), platform=dict(os="unknown", architecture="unknown"))
    evidence["annotations"] = {"vnd.docker.reference.type": "attestation-manifest",
                               "vnd.docker.reference.digest": image["digest"]}
    index = blob(dict(schemaVersion=2, mediaType=r.INDEX, manifests=[image, evidence]), r.INDEX)
    index["annotations"] = {"org.opencontainers.image.ref.name": "latest"}
    (root / "index.json").write_text(json.dumps(dict(schemaVersion=2, manifests=[index])))
    (root / "oci-layout").write_text('{"imageLayoutVersion":"1.0.0"}')
    return index["digest"]


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        env = patch.dict(os.environ, RUNNER_TEMP=temp.name, GITHUB_REPOSITORY="Example/Repo",
                         GITHUB_SHA="1" * 40, LATEST="false", DEFAULT_BRANCH="main",
                         GITHUB_STEP_SUMMARY=temp.name + "/summary")
        env.start()
        self.addCleanup(env.stop)
        self.job = r.Release("2.6.1-private.1")
        self.tested = {n: fixture(self.job.root / n, self.job.labels(n)) for n in r.IMAGES}
        (self.job.root / "tested.json").write_text(json.dumps(self.tested))
        self.registry = {}
        self.writes = []
        def upload(source, target):
            name = Path(source).name
            self.registry[target.removeprefix("docker://")] = self.tested[name]
            self.writes.append(target)
        for key, func in [("copy", upload), ("remote", self.registry.get)]:
            mock = patch.object(r, key, func)
            mock.start()
            self.addCleanup(mock.stop)

    def test_build_names_local_oci_exports(self):
        for name in r.IMAGES:
            with self.subTest(image=name), patch.object(r, "run") as run:
                if name == "arvio-web":
                    artifacts = self.job.root / "context/web/distribution-artifacts"
                    artifacts.mkdir(parents=True)
                    (artifacts / "arvio-source.json").write_text(json.dumps({"sourceCommit": self.job.sha}))
                self.job.build(name)
                args = run.call_args.args
                self.assertEqual(args[args.index("--output") + 1],
                                 f"type=oci,tar=false,name={self.job.ref(name, self.job.version)},"
                                 f"dest={self.job.root / name}")
                self.assertIn("--sbom=true", args)
                self.assertIn("--provenance=mode=min", args)
                self.assertNotIn("--push", args)

    def test_subjectless_attestation_is_rejected(self):
        name = r.IMAGES[0]
        fixture(self.job.root / name, self.job.labels(name), subject=None)
        with self.assertRaisesRegex(ValueError, "arvio-cloud.*no SHA-256 subjects"):
            self.job.check(name)

    def test_wrong_attestation_digest_is_rejected(self):
        name = r.IMAGES[0]
        fixture(self.job.root / name, self.job.labels(name), subject="0" * 64)
        with self.assertRaisesRegex(ValueError, "Attestation subject mismatch.*sha256:" + "0" * 64):
            self.job.check(name)

    def test_oci_artifact_subject(self):
        name = r.IMAGES[0]
        correct = fixture(self.job.root / name, self.job.labels(name), artifact_subject="matching")
        self.assertEqual(self.job.check(name), correct)
        fixture(self.job.root / name, self.job.labels(name), artifact_subject="sha256:" + "0" * 64)
        with self.assertRaisesRegex(ValueError, "OCI attestation manifest subject mismatch"):
            self.job.check(name)

    def test_inputs(self):
        self.assertEqual(r.validate("v2.6.1-private.1", "dry-run", "false"), self.job.version)
        for version in ["latest", "2.6.1", "2.6.1-private.1\nx=y", "../tag", "2.6.1-private.01"]:
            with self.assertRaises(ValueError):
                r.validate(version, "publish", "false")
        with self.assertRaises(ValueError):
            r.validate(self.job.version, "dry-run", "true")

    def test_skip_login_and_upload_in_dry_run(self):
        with patch.dict(os.environ, MODE="dry-run", VERSION=self.job.version, GITHUB_EVENT_NAME="workflow_dispatch",
                        GITHUB_REF="refs/heads/main"), patch.object(r.subprocess, "check_output", return_value=self.job.sha), \
                patch.object(r, "run") as run:
            with self.assertRaises(ValueError):
                r.main("publish")
            run.assert_not_called()

    def test_conflict_before_any_push(self):
        self.registry[self.job.ref(r.IMAGES[-1], self.job.version)] = "other"
        with self.assertRaises(ValueError):
            self.job.publish()
        self.assertFalse(self.writes)

    def test_retry_only_missing_tags(self):
        self.registry[self.job.ref(r.IMAGES[0], self.job.tags[0])] = self.tested[r.IMAGES[0]]
        self.job.publish()
        self.job.publish()
        self.assertEqual(len(self.writes), 5)
        self.assertFalse(any(x.endswith(":latest") for x in self.writes))

    def test_latest_last_and_only_at_tip(self):
        os.environ["LATEST"] = "true"
        with patch.object(r.subprocess, "check_output", return_value="2" * 40):
            with self.assertRaises(ValueError):
                self.job.publish()
        self.assertFalse(self.writes)
        with patch.object(r.subprocess, "check_output", return_value=self.job.sha):
            self.job.publish()
        self.assertEqual(len(self.writes), 9)
        self.assertTrue(all(x.endswith(":latest") for x in self.writes[-3:]))

    def test_missing_sbom(self):
        name = r.IMAGES[-1]
        fixture(self.job.root / name, self.job.labels(name), ["https://slsa.dev/provenance/v0.2"])
        with self.assertRaisesRegex(ValueError, "SBOM"):
            self.job.publish()
        self.assertFalse(self.writes)

    def test_remote_mismatch_stops_promotion(self):
        with patch.object(r, "copy"):
            with self.assertRaisesRegex(ValueError, "Remote digest"):
                self.job.publish()

    def test_wrong_revision(self):
        name = r.IMAGES[0]
        fixture(self.job.root / name, dict(self.job.labels(name), revision="different"))
        with self.assertRaisesRegex(ValueError, "revision"):
            self.job.publish()

    def test_partial_release_restores_by_digest(self):
        name = r.IMAGES[0]
        self.registry[self.job.ref(name, self.job.version)] = self.tested[name]
        with patch.object(r, "copy") as copy:
            self.job.restore()
            copy.assert_called_once_with("docker://ghcr.io/example/" + name + "@" + self.tested[name],
                                         self.job.local(name))

    def test_cannot_publish_untested_images(self):
        (self.job.root / "tested.json").unlink()
        with self.assertRaises(FileNotFoundError):
            self.job.publish()
        self.assertFalse(self.writes)

    def test_smoke_failure_creates_no_approval(self):
        approval = self.job.root / "tested.json"
        with patch.object(r, "run", side_effect=[None, None, None, None, RuntimeError("web")]):
            with self.assertRaisesRegex(RuntimeError, "web"):
                self.job.test()
        self.assertFalse(approval.exists())
        self.assertFalse(self.writes)

    def test_evidence_contains_bound_metadata(self):
        self.job.write_evidence(self.tested)
        directory = self.job.root / "evidence"
        self.assertEqual(json.loads((directory / "release.json").read_text())["indexes"], self.tested)
        for name in r.IMAGES:
            self.assertEqual(len(list(directory.glob(name + "-*.json"))), 3)
            self.assertEqual(json.loads((directory / (name + "-config.json")).read_text())["user"], "node")

    def test_evidence_rejects_sensitive_config_without_printing_value(self):
        name = r.IMAGES[0]
        fixture(self.job.root / name, self.job.labels(name),
                env=["ARVIO_AUTH_SECRET=do-not-log"])
        with self.assertRaisesRegex(ValueError, "^Sensitive image environment names: ARVIO_AUTH_SECRET$"):
            self.job.write_evidence(self.tested)

    def test_compose_failure_blocks_publication(self):
        approval = self.job.root / "tested.json"
        with patch.object(r, "run", side_effect=[None] * 5 + [RuntimeError("compose")]):
            with self.assertRaisesRegex(RuntimeError, "compose"):
                self.job.test()
        self.assertFalse(approval.exists())

    def test_branch_guard(self):
        with patch.dict(os.environ, GITHUB_REF="refs/heads/topic", VERSION=self.job.version, MODE="publish",
                        GITHUB_EVENT_NAME="workflow_dispatch"):
            with self.assertRaisesRegex(ValueError, "default-branch"):
                r.main("publish")
