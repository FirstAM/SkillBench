#!/usr/bin/env bash
# pi dev: curl -fsSL https://pi.dev/install.sh | sh
# Requires Node.js >=22.19 + npm (installed in the image); the package is installed globally via npm.
# Version: PI_DEV_VERSION (latest by default). The binary is linked into BIN_DIR.
set -euo pipefail

VERSION="${PI_DEV_VERSION:-latest}"
BIN_DIR="${BIN_DIR:-/usr/local/bin}"
PREFIX="${PI_DEV_HOME:-/opt/pi-dev}"

mkdir -p "$PREFIX"
# latest = default; pass VERSION through only when a version is explicitly set.
if [ "$VERSION" = "latest" ]; then
    HOME="$PREFIX" sh -c 'curl -fsSL https://pi.dev/install.sh | sh'
else
    HOME="$PREFIX" VERSION="$VERSION" sh -c 'curl -fsSL https://pi.dev/install.sh | sh'
fi

# pi is installed into the npm global prefix (e.g. /usr/bin/pi) — take it from PATH.
bin="$(command -v pi || command -v pi-dev || true)"
[ -n "$bin" ] || { echo "pi dev: бинарь не найден после установки" >&2; exit 1; }

name="$(basename "$bin")"
[ "$bin" = "$BIN_DIR/$name" ] || ln -sf "$bin" "$BIN_DIR/$name"
echo "pi dev installed: $bin"
