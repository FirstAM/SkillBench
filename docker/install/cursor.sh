#!/usr/bin/env bash
# Cursor CLI (cursor-agent): curl https://cursor.com/install -fsS | bash
# The installer manages its own versioning (no version argument). The binary is linked into BIN_DIR.
# Auth is NOT baked into the image — pass CURSOR_API_KEY at runtime (or mount an authenticated ~/.cursor).
set -euo pipefail

BIN_DIR="${BIN_DIR:-/usr/local/bin}"
PREFIX="${CURSOR_HOME:-/opt/cursor}"

mkdir -p "$PREFIX"
HOME="$PREFIX" bash -c 'curl -fsS https://cursor.com/install | bash'

# The installer puts the launcher in ~/.local/bin/cursor-agent.
bin="$PREFIX/.local/bin/cursor-agent"
[ -e "$bin" ] || bin="$(find "$PREFIX" -name cursor-agent \( -type f -o -type l \) | head -1)"
[ -n "$bin" ] && [ -e "$bin" ] || { echo "cursor: бинарь cursor-agent не найден под $PREFIX" >&2; exit 1; }

ln -sf "$bin" "$BIN_DIR/cursor-agent"
chmod -R a+rX "$PREFIX"
"$BIN_DIR/cursor-agent" --version
