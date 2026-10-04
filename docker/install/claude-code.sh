#!/usr/bin/env bash
# Claude Code: curl -fsSL https://claude.ai/install.sh | bash
# Version: CLAUDE_CODE_VERSION (stable by default) — passed as an argument.
set -euo pipefail

VERSION="${CLAUDE_CODE_VERSION:-stable}"
BIN_DIR="${BIN_DIR:-/usr/local/bin}"
PREFIX="${CLAUDE_CODE_HOME:-/opt/claude-code}"

mkdir -p "$PREFIX"
# stable — the installer's default; pass an explicit argument only for a specific version.
if [ "$VERSION" = "stable" ]; then
    HOME="$PREFIX" bash -c 'curl -fsSL https://claude.ai/install.sh | bash'
else
    HOME="$PREFIX" bash -c 'curl -fsSL https://claude.ai/install.sh | bash -s "$0"' "$VERSION"
fi

# The installer puts the launcher in ~/.local/bin/claude (a symlink to the versioned binary).
bin="$PREFIX/.local/bin/claude"
[ -e "$bin" ] || bin="$(find "$PREFIX" -name claude \( -type f -o -type l \) | head -1)"
[ -n "$bin" ] && [ -e "$bin" ] || { echo "claude: бинарь не найден под $PREFIX" >&2; exit 1; }

ln -sf "$bin" "$BIN_DIR/claude"
chmod -R a+rX "$PREFIX"
"$BIN_DIR/claude" --version
