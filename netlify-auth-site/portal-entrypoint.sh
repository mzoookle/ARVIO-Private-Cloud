#!/bin/sh
set -eu

: "${APP_ANON_KEY:?APP_ANON_KEY must be set}"
: "${ARVIO_WEB_ORIGIN:?ARVIO_WEB_ORIGIN must be set}"

# Only public values belong here. Encode UTF-8 bytes before generating JavaScript.
encode() {
  printf '%s' "$1" | base64 | tr -d '\n'
}
render_config() {
cat <<JS
(() => {
  const decode = value => new TextDecoder().decode(Uint8Array.from(atob(value), c => c.charCodeAt(0)));
  window.ARVIO_APP_ANON_KEY = decode("$(encode "$APP_ANON_KEY")");
  window.ARVIO_WEB_ORIGIN = decode("$(encode "$ARVIO_WEB_ORIGIN")");
  window.ARVIO_OIDC_ENABLED = decode("$(encode "${ARVIO_OIDC_ENABLED:-false}")") === "true";
  window.ARVIO_AUTH_PORTAL_ORIGIN = decode("$(encode "${ARVIO_AUTH_PORTAL_ORIGIN:-}")");
  window.ARVIO_PORTAL_BASE_PATH = "/portal";
  window.ARVIO_CLOUD_API_BASE_PATH = "/api/cloud";
})();
JS
}

if [ "${1:-}" = "--print-config" ]; then
  render_config
  exit 0
fi
render_config > /tmp/portal-config.js

exec nginx -g 'daemon off;'
