# syntax=docker/dockerfile:1.7
# Self-contained PoC: transparent offline HTTP/HTTPS interception + dataset-driven mocks.
# Not the skillbench image — a standalone proof that a skill's network calls can be captured
# and mocked in Docker regardless of which client (curl/python/node) makes them.
#
#   docker build -t skillbench-capture docker/capture
#   docker run --rm --cap-add=NET_ADMIN \
#     -v "$(pwd)/docker/capture/mocks.example.json:/capture/mocks.json:ro" \
#     skillbench-capture
#
# Default command is the 3-client smoke test; override to run anything:
#   docker run --rm --cap-add=NET_ADMIN ... skillbench-capture curl -s https://swapi.dev/...
FROM ubuntu:noble

RUN set -eux; \
    export DEBIAN_FRONTEND=noninteractive; \
    apt-get update; \
    apt-get install -y --no-install-recommends \
        mitmproxy ca-certificates iptables curl python3 nodejs; \
    apt-get clean; rm -rf /var/lib/apt/lists/*

COPY mock_addon.py entrypoint.sh smoke.sh /capture/
COPY mocks.example.json /capture/mocks.json
RUN chmod +x /capture/entrypoint.sh /capture/smoke.sh

ENTRYPOINT ["/capture/entrypoint.sh"]
CMD ["/capture/smoke.sh"]
