#!/usr/bin/env bash
# opencode — install from a prebuilt release binary (faster and simpler than curl|bash install).
# The release contains a single `opencode` file in opencode-linux-<arch>.tar.gz.
# Version: OPENCODE_VERSION (latest by default). The binary is linked into BIN_DIR.
set -euo pipefail

VERSION="${OPENCODE_VERSION:-latest}"
BIN_DIR="${BIN_DIR:-/usr/local/bin}"
PREFIX="${OPENCODE_HOME:-/opt/opencode}"

case "$(uname -m)" in
    aarch64 | arm64) ARCH=arm64 ;;
    x86_64 | amd64)  ARCH=x64 ;;
    *) echo "opencode: неизвестная архитектура $(uname -m)" >&2; exit 1 ;;
esac
ASSET="opencode-linux-${ARCH}.tar.gz"

if [ "$VERSION" = "latest" ]; then
    API="https://api.github.com/repos/sst/opencode/releases/latest"
else
    API="https://api.github.com/repos/sst/opencode/releases/tags/${VERSION}"
fi

# browser_download_url may point to a mirror/fork — take the URL as-is from the release.
URL="$(curl -fsSL "$API" | grep -oE "https://[^\"]*/${ASSET}" | head -1)"
[ -n "$URL" ] || { echo "opencode: ассет $ASSET не найден в релизе ($API)" >&2; exit 1; }

mkdir -p "$PREFIX"
echo "opencode: качаю $URL"
curl -fsSL "$URL" | tar -xz -C "$PREFIX"
[ -f "$PREFIX/opencode" ] || { echo "opencode: бинарь не найден после распаковки в $PREFIX" >&2; exit 1; }

chmod +x "$PREFIX/opencode"
ln -sf "$PREFIX/opencode" "$BIN_DIR/opencode"
"$BIN_DIR/opencode" --version
