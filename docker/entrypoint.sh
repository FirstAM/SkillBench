#!/usr/bin/env bash
# Entrypoint of the skillbench image.
#
# The config and (if needed) datasets are taken READY-MADE from the mounted /work volume.
# Reports and logs (result/, logs/) are written to the working directory.
#
# The container starts as root. If the dataset referenced by the config has a "mocks" section,
# the entrypoint first turns on transparent OFFLINE interception of all outbound HTTP/HTTPS
# (mitmproxy + iptables — the mechanism proven in docker/capture; needs cap NET_ADMIN, see
# docker-compose.yml): mocked requests get canned replies, unmocked ones get 599 and never
# leave the container. Then it drops privileges and runs the jar as the 'skillbench' user —
# without mocks the run is identical to the plain one. The captured-request log is copied to
# logs/captured-requests.jsonl next to the session logs.
#
#   docker run -v "$(pwd)/work:/work" skillbench run  -c /work/skillbench.yaml
#   docker run -v "$(pwd)/work:/work" skillbench tune -c /work/skillbench.yaml
set -euo pipefail

JAR=/app/skillbench.jar
JAVA_OPTS="${JAVA_OPTS:--Dfile.encoding=UTF-8}"   # keep Cyrillic logs readable
WORKDIR="${WORKDIR:-/work}"                        # volume with ready configs; output goes here too
RUN_USER=skillbench
MITM_USER=mitmuser
MITM_PORT=8081

# Run a command as the unprivileged bench user (no-op if the container was started non-root).
as_run_user() {
    if [ "$(id -u)" = 0 ]; then
        setpriv --reuid="$RUN_USER" --regid="$RUN_USER" --init-groups "$@"
    else
        "$@"
    fi
}

# Working directory: relative paths in the config (dataset, etc.) and output (result/, logs/)
# are resolved from here. Writability is checked as the bench user (root always passes the test).
# If the volume isn't writable (bind-mount of a host dir with a foreign uid), don't fail — fall
# back to /app (baked in, always writable; output is lost with --rm).
if mkdir -p "$WORKDIR" 2>/dev/null && as_run_user touch "$WORKDIR/.wtest" 2>/dev/null; then
    rm -f "$WORKDIR/.wtest"
    cd "$WORKDIR"
else
    echo "ВНИМАНИЕ: $WORKDIR недоступен для записи — отчёты/логи пойдут в /app (потеряются при --rm)." >&2
    echo "         Для сохранения смонтируй named volume (-v name:/work) или host-папку с правами на запись." >&2
    cd /app
fi

# --- offline mocks (dataset-driven) -------------------------------------------------------
# Config path = the argument after -c (default /work/skillbench.yaml); the dataset path is its
# `dataset:` line. If the dataset has a non-empty "mocks" array, extract it and enable capture.
CONFIG=/work/skillbench.yaml
prev=""
for arg in "$@"; do
    [ "$prev" = "-c" ] && CONFIG="$arg"
    prev="$arg"
done

MOCKS_FILE=""
if [ -f "$CONFIG" ]; then
    DATASET=$(sed -n 's/^dataset:[[:space:]]*//p' "$CONFIG" | head -1 | tr -d '"' | tr -d "'")
    if [ -n "$DATASET" ] && [ -f "$DATASET" ]; then
        MOCKS_FILE=$(python3 - "$DATASET" /tmp/skillbench-mocks.json <<'PY'
import json, sys
mocks = json.load(open(sys.argv[1])).get("mocks") or []
if mocks:
    json.dump(mocks, open(sys.argv[2], "w"), ensure_ascii=False)
    print(sys.argv[2])
PY
) || { echo "ВНИМАНИЕ: не удалось прочитать mocks из $DATASET — мокирование выключено." >&2; MOCKS_FILE=""; }
    fi
fi

MITM_PID=""
CAPTURE_LOG=/tmp/captured-requests.jsonl
if [ -n "$MOCKS_FILE" ]; then
    if [ "$(id -u)" != 0 ]; then
        echo "ошибка: датасет содержит mocks, а контейнер стартовал не под root — мокирование (iptables) невозможно." >&2
        exit 1
    fi
    id -u "$MITM_USER" >/dev/null 2>&1 || useradd --create-home --uid 1500 "$MITM_USER"
    CA="/home/$MITM_USER/.mitmproxy/mitmproxy-ca-cert.pem"
    : > "$CAPTURE_LOG"; chmod 666 "$CAPTURE_LOG"

    echo "[mocks] датасет содержит mocks — включаю офлайн-перехват HTTP/HTTPS ($MOCKS_FILE)"
    su "$MITM_USER" -s /bin/bash -c "MOCKS_FILE='$MOCKS_FILE' CAPTURE_LOG='$CAPTURE_LOG' \
      mitmdump --mode transparent -q --set connection_strategy=lazy \
      --listen-host 0.0.0.0 --listen-port $MITM_PORT -s /app/capture/mock_addon.py" &
    MITM_PID=$!

    # Wait for the CA to be generated on first start, then trust it across the image's clients.
    for _ in $(seq 1 40); do [ -f "$CA" ] && break; sleep 0.5; done
    [ -f "$CA" ] || { echo "ошибка: mitmproxy не сгенерировал CA" >&2; exit 1; }
    cp "$CA" /usr/local/share/ca-certificates/mitmproxy-mock.crt
    update-ca-certificates >/dev/null 2>&1
    export NODE_EXTRA_CA_CERTS="$CA"
    export SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt
    export REQUESTS_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt
    export CURL_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt

    # Redirect all outbound HTTP/HTTPS into the mock, excluding mitmproxy's own uid FIRST
    # (otherwise its traffic loops back into itself). Model-server traffic (port 8080) is untouched.
    iptables -t nat -A OUTPUT -p tcp -m owner --uid-owner "$MITM_USER" -j RETURN 2>/dev/null \
        || { echo "ошибка: iptables недоступен — контейнеру нужен cap NET_ADMIN (docker-compose.yml: cap_add)." >&2; exit 1; }
    iptables -t nat -A OUTPUT -p tcp --dport 80  -j REDIRECT --to-ports "$MITM_PORT"
    iptables -t nat -A OUTPUT -p tcp --dport 443 -j REDIRECT --to-ports "$MITM_PORT"
fi

set +e
as_run_user java $JAVA_OPTS -jar "$JAR" "$@"
RC=$?
set -e

if [ -n "$MITM_PID" ]; then
    mkdir -p logs && cp "$CAPTURE_LOG" logs/captured-requests.jsonl 2>/dev/null || true
    kill "$MITM_PID" 2>/dev/null || true
fi
exit $RC
