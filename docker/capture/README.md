# Capture PoC — offline interception & mocking of a skill's network calls

Proves that in Docker we can capture and mock **any** outbound HTTP/HTTPS a skill makes,
without knowing in advance which host it calls or which client (curl/python/node/…) it uses,
and without going online. This is the mechanism behind dataset-driven, offline skill benchmarking.

## How it works

1. **mitmproxy** runs in transparent mode with an offline mock addon (`mock_addon.py`).
2. Its **CA is installed broadly** so the container's clients trust our on-the-fly certs:
   system store (curl/wget), `NODE_EXTRA_CA_CERTS` (node), `SSL_CERT_FILE`/`REQUESTS_CA_BUNDLE`
   (python/openssl). The client set is finite because it's **our** image — that's why the
   "unknown client" problem disappears in Docker (unlike on the host).
3. **iptables** redirects all outbound `tcp:80/443` into mitmproxy.
4. The addon replies from `mocks.json`; **unmocked requests get 599 and are never forwarded**,
   so the run is fully offline and unmocked calls show up as failures. Every request is logged
   to `requests.jsonl`.

Why it works for HTTPS with an unknown client: TLS forbids intercepting a client that doesn't
trust you — so we make the client trust us (step 2), which we can only do reliably because we
built the image (step 2's client list is known and finite).

## Run

```bash
docker build -t skillbench-capture docker/capture
docker run --rm --cap-add=NET_ADMIN skillbench-capture
```

Expected: curl, python and node all print the mocked Luke Skywalker JSON; the call to the
unmocked `example.com` returns `http_status=599`; the captured-requests log lists all four.

Use your own mocks:

```bash
docker run --rm --cap-add=NET_ADMIN \
  -v "$(pwd)/my-mocks.json:/capture/mocks.json:ro" \
  skillbench-capture curl -s https://any-host.example/whatever
```

## mocks.json format

```json
[
  { "match":    { "method": "GET", "url": "swapi\\.dev/api/people/.*search=Luke" },
    "response": { "status": 200, "headers": { "content-type": "application/json" },
                  "body": { "results": [ { "name": "Luke Skywalker" } ] } } }
]
```

- `match.url` is a regex tested against the full URL; `match.method` is optional.
- `response.body` may be a JSON value (serialized) or a string.

## Caveats / follow-ups

- Needs `--cap-add=NET_ADMIN` for iptables.
- DNS must resolve (a socket needs *some* ip) — no real payload leaves, but a DNS lookup does.
  For a full airgap add a dnsmasq wildcard (`address=/#/127.0.0.1`) and point resolv.conf at it;
  mitmproxy still recovers the real host from TLS SNI / the HTTP Host header.
- QUIC/HTTP3 (UDP:443) bypasses the tcp redirect — block UDP:443 to force a TCP fallback.
- Cert-pinned clients will fail by design (rare among CLI tools).
