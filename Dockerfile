# syntax=docker/dockerfile:1.7
ARG BASE_IMAGE=ubuntu:noble
FROM ${BASE_IMAGE}

ARG OPENCODE_VERSION=latest
ARG CLAUDE_CODE_VERSION=stable
ARG PI_DEV_VERSION=latest
ARG NODE_MAJOR=22

# JDK (Amazon Corretto 21) — runs skillbench.jar.
# Node.js — in case of a runtime fetch of the opencode npm provider (@ai-sdk/openai-compatible);
# the opencode binary itself is self-contained, so node is questionable and can be removed once confirmed.
RUN set -eux; \
    export DEBIAN_FRONTEND=noninteractive; \
    apt-get update; \
    apt-get install -y --no-install-recommends ca-certificates curl gnupg tar gzip; \
    curl -fsSL https://apt.corretto.aws/corretto.key | gpg --dearmor -o /usr/share/keyrings/corretto.gpg; \
    echo "deb [signed-by=/usr/share/keyrings/corretto.gpg] https://apt.corretto.aws stable main" \
        > /etc/apt/sources.list.d/corretto.list; \
    curl -fsSL "https://deb.nodesource.com/setup_${NODE_MAJOR}.x" | bash -; \
    apt-get update; \
    apt-get install -y --no-install-recommends java-21-amazon-corretto-jdk nodejs; \
    java -version; node --version; \
    apt-get clean; rm -rf /var/lib/apt/lists/*

# Executor CLIs: opencode (prebuilt release binary), claude-code and pi (official installers).
# The judge/tuner talk over HTTP (anthropic-api / openai-api) and need no CLI — codex is not
# installed (its install script remains in docker/install/ in case it is needed).
COPY docker/install/opencode.sh docker/install/claude-code.sh docker/install/pi-dev.sh /opt/install/
RUN chmod +x /opt/install/*.sh \
    && OPENCODE_VERSION="$OPENCODE_VERSION" /opt/install/opencode.sh \
    && CLAUDE_CODE_VERSION="$CLAUDE_CODE_VERSION" /opt/install/claude-code.sh \
    && PI_DEV_VERSION="$PI_DEV_VERSION" /opt/install/pi-dev.sh

# cursor-agent (Cursor CLI) — a separate layer so adding it doesn't invalidate the ones above.
# Auth is runtime-only: CURSOR_API_KEY env var (or a mounted authenticated ~/.cursor).
COPY docker/install/cursor.sh /opt/install/cursor.sh
RUN chmod +x /opt/install/cursor.sh && /opt/install/cursor.sh

RUN useradd --create-home --uid 10001 skillbench
WORKDIR /app

# Offline mocking of a skill's network calls (mechanism: docker/capture). The entrypoint turns it
# on when the dataset has a "mocks" section: mitmproxy intercepts all outbound HTTP/HTTPS and
# answers from the mocks; iptables needs cap NET_ADMIN at runtime (set in docker-compose.yml).
RUN set -eux; \
    export DEBIAN_FRONTEND=noninteractive; \
    apt-get update; \
    apt-get install -y --no-install-recommends mitmproxy iptables; \
    apt-get clean; rm -rf /var/lib/apt/lists/*
COPY docker/capture/mock_addon.py /app/capture/mock_addon.py

# We put ONLY the jar + entrypoint into the image. Datasets and skills are NOT baked in — mounted at runtime.
COPY app/skillbench.jar /app/skillbench.jar
COPY docker/entrypoint.sh /app/entrypoint.sh

# Mount points (created empty, populated via -v at runtime):
#   /work  — folder with the config; reports/logs are written here too (cwd)
#   /work/.agents/skills — mount your skills here (opencode looks them up project-locally from cwd=/work)
#   /data  — mount your datasets here (the config references /data/<file>.json)
# /home/skillbench/.config — runtime state of the CLIs (opencode/claude/pi create their own dirs
# under $HOME, it just needs an owner).
RUN chmod +x /app/entrypoint.sh \
    && mkdir -p /work /data /home/skillbench/.config \
    && chown -R skillbench:skillbench /app /work /data /home/skillbench

# /work — volume with a READY config (and, optionally, your own datasets); reports/logs are written here too.
VOLUME ["/work"]

# The container starts as root: the entrypoint sets up mock interception (iptables) when the
# dataset asks for it, then drops privileges and runs the jar as the 'skillbench' user.
ENV HOME=/home/skillbench \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8

# The config is taken ready-made from the /work volume. Default is /work/skillbench.yaml; a custom
# path/command (run|tune) can be passed as arguments: docker run -v ./cfg:/work <img> tune -c /work/my.yaml
ENTRYPOINT ["/app/entrypoint.sh"]
CMD ["run", "-c", "/work/skillbench.yaml"]
