# Building the image

The image bundles the executor CLIs (**opencode**, **claude-code**, **pi**) and the skillbench jar.
Datasets, skills, and configs are **not** baked in — they are mounted at runtime (the
`docker-compose.yml` volumes). The judge/tuner talk over HTTP (`anthropic-api` / `openai-api`) and
need no CLI in the image.

## Build

The image copies a prebuilt `app/skillbench.jar`, so build the jar first, then the image:

```bash
./gradlew jar
docker compose build
```

`./skillbench build` does both in one step — and the first `./skillbench run` builds automatically,
so normally you never run this by hand.

## Build args

Pin versions via the `build.args` in `docker-compose.yml` (or `docker build --build-arg NAME=value`):

- `OPENCODE_VERSION` — opencode version (default `latest`)
- `CLAUDE_CODE_VERSION` — Claude Code version (default `stable`)
- `PI_DEV_VERSION` — pi version (default `latest`)
- `BASE_IMAGE` — base image (default `ubuntu:noble`)

## Publish

_(TODO: registry login + tag + push.)_
