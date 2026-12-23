"""Exercise the packaged Compose layout on a disposable Docker daemon project."""
import json
import os
from pathlib import Path
import secrets
import base64
import subprocess
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[2]
APPS = ("arvio-cloud", "arvio-portal", "arvio-web")


def smoke(images):
    project = "arviosmoke" + secrets.token_hex(8)
    password = secrets.token_hex(32)
    with TemporaryDirectory() as tmp:
        directory = Path(tmp)
        envfile = directory / "test.env"
        envfile.write_text("\n".join([
            "HOST_NAME=arvio.example.org", "ARVIO_IMAGE_TAG=ci",
            "POSTGRES_PASSWORD=" + password,
            "ARVIO_DATABASE_URL=postgresql://arvio:" + password + "@db/arvio_cloud",
            "ARVIO_AUTH_SECRET=" + secrets.token_hex(32),
            "ARVIO_BLOB_ENCRYPTION_KEY=" + secrets.token_hex(32),
            "ARVIO_CREDENTIAL_ENCRYPTION_KEY=" + base64.b64encode(secrets.token_bytes(32)).decode(),
            "APP_ANON_KEY=" + secrets.token_hex(32), "TMDB_API_KEY=ci-only",
        ]) + "\n")
        envfile.chmod(0o600)
        override = directory / "override.json"
        services = {name: {"container_name": project + "-" + name}
                    for name in ("db", *APPS)}
        for name, image in zip(APPS, images, strict=True):
            services[name]["image"] = image
        override.write_text(json.dumps({"services": services, "networks": {
            "default": {"internal": True}}}))
        # Ignore host application variables. Preserve only Docker client settings.
        env = {k: v for k, v in os.environ.items() if k in (
            "PATH", "HOME", "DOCKER_HOST", "DOCKER_CONTEXT", "DOCKER_CONFIG",
            "DOCKER_TLS_VERIFY", "DOCKER_CERT_PATH", "XDG_RUNTIME_DIR")}
        args = ["docker", "compose", "-p", project, "--env-file", str(envfile),
                "-f", str(ROOT / "compose.ghcr.yaml"), "-f", str(override)]

        def compose(*command, **options):
            return subprocess.run([*args, *command], cwd=ROOT, env=env,
                                  check=True, **options)

        def sql(database, query):
            return compose("exec", "-T", "db", "psql", "-X", "-v", "ON_ERROR_STOP=1",
                           "-U", "arvio", "-d", database, "-Atc", query,
                           capture_output=True).stdout.strip()

        def sessions(write):
            code = """
const fs = require('node:fs');
const assert = require('node:assert/strict');
for (const key of ['SIMKL_SESSION_DIR','WETRAKR_SESSION_DIR']) {
  const file = process.env[key] + '/ci-persistence-probe';
  if (process.argv[1] === 'write') fs.writeFileSync(file, key);
  else assert.equal(fs.readFileSync(file, 'utf8'), key);
}
"""
            compose("exec", "-T", "arvio-web", "node", "-e", code,
                    "write" if write else "read")

        try:
            compose("config", "-q")
            compose("pull", "db")
            compose("up", "-d", "--no-build", "--pull", "never", "--wait", "--wait-timeout", "240")
            sql("arvio_cloud", "CREATE TABLE ci_release_probe (value text); INSERT INTO ci_release_probe VALUES ('saved');")
            sessions(True)
            compose("stop", *APPS)
            with (directory / "cloud.dump").open("wb") as dump:
                compose("exec", "-T", "db", "pg_dump", "-U", "arvio", "-d", "arvio_cloud", "-Fc", stdout=dump)
            sql("postgres", "CREATE DATABASE ci_restore")
            with (directory / "cloud.dump").open("rb") as dump:
                compose("exec", "-T", "db", "pg_restore", "--exit-on-error", "--single-transaction",
                        "-U", "arvio", "-d", "ci_restore", stdin=dump)
            if sql("ci_restore", "SELECT value FROM ci_release_probe") != b"saved":
                raise RuntimeError("Restored database probe missing")
            compose("up", "-d", "--no-build", "--pull", "never", "--force-recreate",
                    "--wait", "--wait-timeout", "240")
            if sql("arvio_cloud", "SELECT value FROM ci_release_probe") != b"saved":
                raise RuntimeError("Database persistence probe missing")
            sessions(False)
            print("Packaged Compose, database restore and session persistence probes passed")
        finally:
            # Only this randomly named smoke project, including its fresh volumes.
            compose("down", "-v", "--remove-orphans")


if __name__ == "__main__":
    import sys
    if len(sys.argv) != 4:
        raise SystemExit("Usage: smoke-compose.py CLOUD_IMAGE PORTAL_IMAGE WEB_IMAGE")
    smoke(sys.argv[1:])
