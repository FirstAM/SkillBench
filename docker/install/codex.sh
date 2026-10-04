#!/usr/bin/env bash
# codex: curl -fsSL https://chatgpt.com/codex/install.sh | sh
# Version: CODEX_VERSION (latest by default). The binary is linked into BIN_DIR.
set -euo pipefail

VERSION="${CODEX_VERSION:-latest}"
BIN_DIR="${BIN_DIR:-/usr/local/bin}"
PREFIX="${CODEX_HOME:-/opt/codex}"

mkdir -p "$PREFIX"
# latest = default; pass VERSION through only when a version is explicitly set.
if [ "$VERSION" = "latest" ]; then
    HOME="$PREFIX" sh -c 'curl -fsSL https://chatgpt.com/codex/install.sh | sh'
else
    HOME="$PREFIX" VERSION="$VERSION" sh -c 'curl -fsSL https://chatgpt.com/codex/install.sh | sh'
fi

bin="$(find "$PREFIX" -name codex \( -type f -o -type l \) | head -1)"
[ -n "$bin" ] || { echo "codex: бинарь не найден под $PREFIX" >&2; exit 1; }

ln -sf "$bin" "$BIN_DIR/codex"
chmod -R a+rX "$PREFIX"
"$BIN_DIR/codex" --version
