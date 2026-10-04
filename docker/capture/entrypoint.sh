#!/usr/bin/env bash
# PoC entrypoint: transparent offline HTTP/HTTPS interception in a container.
#
#   1. start mitmproxy (transparent, offline mock addon) as a dedicated user — it generates its CA;
#   2. install that CA broadly so the container's clients trust our fake certs:
#        - system store (curl/wget/most tools),
#        - NODE_EXTRA_CA_CERTS (node bundles its own store),
#        - SSL_CERT_FILE / REQUESTS_CA_BUNDLE (python/openssl);
#   3. iptables-redirect all outbound tcp:80/443 into mitmproxy, EXCLUDING mitmproxy's own uid
#      (otherwise its traffic loops back into itself → fd exhaustion);
#   4. run the passed command, then print the captured request log.
#
# Needs --cap-add=NET_ADMIN (for iptables). No real payload leaves — every connection is
# redirected into the offline mock. For a full airgap add a dnsmasq wildcard (see README).
set -euo pipefail

CAP=/capture
MITM_PORT=8080
MITM_USER=mitmuser
ulimit -n 8192 2>/dev/null || true

id -u "$MITM_USER" >/dev/null 2>&1 || useradd --create-home --uid 1500 "$MITM_USER"
CA="/home/$MITM_USER/.mitmproxy/mitmproxy-ca-cert.pem"

export MOCKS_FILE="${MOCKS_FILE:-$CAP/mocks.json}"
export CAPTURE_LOG="${CAPTURE_LOG:-$CAP/requests.jsonl}"
: > "$CAPTURE_LOG"; chmod 666 "$CAPTURE_LOG"

echo "[capture] starting transparent mock proxy (mocks: $MOCKS_FILE)"
su "$MITM_USER" -c "MOCKS_FILE='$MOCKS_FILE' CAPTURE_LOG='$CAPTURE_LOG' \
  mitmdump --mode transparent -q --set connection_strategy=lazy \
  --listen-host 0.0.0.0 --listen-port $MITM_PORT -s $CAP/mock_addon.py" &
MITM_PID=$!

# Wait for the CA to be generated on first start.
for _ in $(seq 1 40); do [ -f "$CA" ] && break; sleep 0.5; done
[ -f "$CA" ] || { echo "[capture] mitmproxy CA was not generated" >&2; exit 1; }

# Trust our CA across the known client runtimes in this image.
cp "$CA" /usr/local/share/ca-certificates/mitmproxy-mock.crt
update-ca-certificates >/dev/null 2>&1
export NODE_EXTRA_CA_CERTS="$CA"
export SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt
export REQUESTS_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt
export CURL_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt

# Redirect all outbound HTTP/HTTPS into the mock. Exclude mitmproxy's own uid FIRST so its
# traffic is not re-redirected into itself (that loop is what exhausts file descriptors).
iptables -t nat -A OUTPUT -p tcp -m owner --uid-owner "$MITM_USER" -j RETURN
iptables -t nat -A OUTPUT -p tcp --dport 80  -j REDIRECT --to-ports "$MITM_PORT"
iptables -t nat -A OUTPUT -p tcp --dport 443 -j REDIRECT --to-ports "$MITM_PORT"

echo "[capture] ready — running: $*"
echo
set +e
"$@"
RC=$?
set -e

echo
echo "[capture] ===== captured requests ($CAPTURE_LOG) ====="
cat "$CAPTURE_LOG" 2>/dev/null || true
kill "$MITM_PID" 2>/dev/null || true
exit $RC
