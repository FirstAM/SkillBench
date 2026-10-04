#!/usr/bin/env bash
# Thin wrapper: run skillbench in Docker via docker-compose (mounts + host networking preset).
#
#   ./skillbench.sh build                        # build the jar + image (optional; done on first run)
#   ./skillbench.sh run  -c /work/skillbench.yaml
#   ./skillbench.sh tune -c /work/date-normalizer.yaml
#
# Configs live in example/configs-examples/ (mounted at /work); pass any of them to -c.
set -euo pipefail
cd "$(dirname "$0")"

# Use the Compose v2 plugin if present, else the standalone docker-compose.
if docker compose version >/dev/null 2>&1; then
  COMPOSE="docker compose"
elif command -v docker-compose >/dev/null 2>&1; then
  COMPOSE="docker-compose"
else
  echo "skillbench: need Docker Compose (the 'docker compose' plugin or 'docker-compose')." >&2
  exit 1
fi

# Build the jar + image on first use (or when called as `./skillbench.sh build`).
if [ "${1:-}" = "build" ] || ! docker image inspect skillbench >/dev/null 2>&1; then
  ./gradlew jar
  $COMPOSE build
  [ "${1:-}" = "build" ] && exit 0
fi

exec $COMPOSE run --rm skillbench "$@"
