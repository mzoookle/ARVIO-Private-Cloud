"""Compare rendered deployments without loading operator credentials or starting Docker."""
import json
import os
from pathlib import Path
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[2]
COMPOSE = [os.environ["COMPOSE_BIN"]] if "COMPOSE_BIN" in os.environ else ["docker", "compose"]
TAG = "2.6.1-private.1"
APPS = ("arvio-cloud", "arvio-portal", "arvio-web")


class ComposeTest(unittest.TestCase):
    def render(self, *files, missing=None, **overrides):
        env = dict(PATH=os.environ["PATH"], HOST_NAME="test.example.org",
                   ARVIO_IMAGE_TAG=TAG, POSTGRES_PASSWORD="test",
                   ARVIO_DATABASE_URL="postgresql://arvio:test@db/arvio_cloud",
                   ARVIO_AUTH_SECRET="auth", ARVIO_BLOB_ENCRYPTION_KEY="blob",
                   ARVIO_CREDENTIAL_ENCRYPTION_KEY="credentials",
                   APP_ANON_KEY="app", TMDB_API_KEY="tmdb", **overrides)
        if missing:
            env[missing] = ""
        args = [*COMPOSE, "-p", "testarvio", "--env-file", ".env.example"]
        for file in files:
            args.extend(["-f", file])
        result = subprocess.run([*args, "config", "--format", "json"], env=env,
                                cwd=ROOT, capture_output=True, text=True)
        if missing:
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(missing, result.stderr)
            return
        self.assertEqual(result.returncode, 0, result.stderr)
        return json.loads(result.stdout)

    def test_package_parity(self):
        for extra in ([], ["compose.android.yaml"]):
            with self.subTest(extra=extra):
                expected = self.render("compose.yaml", *extra)
                actual = self.render("compose.ghcr.yaml", *extra)
                for app in APPS:
                    service = expected["services"][app]
                    del service["build"]
                    service["image"] = f"ghcr.io/mzoookle/{app}:{TAG}"
                self.assertEqual(actual, expected)
                for service in actual["services"].values():
                    self.assertNotIn("build", service)
                    self.assertFalse(service.get("ports"))

    def test_required_inputs(self):
        for key in ("ARVIO_IMAGE_TAG", "HOST_NAME", "ARVIO_CREDENTIAL_ENCRYPTION_KEY"):
            with self.subTest(key=key):
                self.render("compose.ghcr.yaml", missing=key)

    def test_host_proxy(self):
        actual = self.render("compose.ghcr.yaml", "compose.loopback.yaml")
        for app, host, target in zip(APPS, (3001, 8080, 3000), (3000, 8080, 3000)):
            ports = actual["services"][app].pop("ports")
            self.assertEqual([(p["host_ip"], int(p["published"]), p["target"]) for p in ports],
                             [("127.0.0.1", host, target)])
        self.assertEqual(actual, self.render("compose.ghcr.yaml"))
