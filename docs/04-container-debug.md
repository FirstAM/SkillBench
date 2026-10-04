# Debugging the container

Quick recipes for inspecting the skillbench image and diagnosing a failing run.

## Get a shell inside

With the mounts preset (same environment a run sees):

```bash
docker compose run --rm --entrypoint bash skillbench
```

Image only, no mounts (for checking the image itself):

```bash
docker run -it --rm --entrypoint bash skillbench          # as user skillbench (uid 10001)
docker run -it --rm --user root --entrypoint bash skillbench   # as root
```

## What is where

| Path | Contents |
|:-----|:---------|
| `/usr/local/bin/` | `opencode`, `claude`, `pi` |
| `/app/` | `skillbench.jar`, `entrypoint.sh` |
| `/work` | config mount; reports (`result/`) and logs (`logs/`) are written here |
| `/data` | datasets mount |
| `/home/skillbench/` | runtime state of the CLIs (`.config/`, `.claude/`, …) |

## Sanity checks

```bash
# the executor CLIs are present and runnable
docker run --rm --entrypoint bash skillbench -c \
  'opencode --version && claude --version && pi --version'

# the jar starts and shows its CLI help
docker run --rm skillbench --help
```

## Debugging a run

Open a shell with the mounts, then launch the jar by hand — this lets you rerun with different
flags without restarting the container:

```bash
docker compose run --rm --entrypoint bash skillbench

# inside:
java -jar /app/skillbench.jar run -c /work/skillbench.yaml
```

Extra JVM flags go through `JAVA_OPTS`:

```bash
docker compose run --rm -e JAVA_OPTS="-Dfile.encoding=UTF-8 -Xmx2g" skillbench run -c /work/skillbench.yaml
```

## Common issues

- **`/work` is not writable** — the container runs as uid 10001; a bind-mounted host dir owned by
  another uid may be read-only for it. The entrypoint warns and falls back to `/app`, so reports are
  lost with `--rm`. Fix: `chmod`/`chown` the host dir, or use a named volume.
- **Harness reports the CLI binary is missing** — check the binary the config expects
  (`options.bin`, defaults `opencode` / `claude` / `pi`) is on `PATH` (see sanity checks above).
- **API errors from the judge/executor** — verify the keys/base URLs reach the container
  (`docker compose run -e ANTHROPIC_API_KEY=... -e OPENAI_API_KEY=... skillbench ...`); from a shell,
  `env` shows what actually arrived. For local model servers, the container reaches the host at
  `host.docker.internal` (preset in `docker-compose.yml`).
- **Cyrillic mojibake in logs** — keep `-Dfile.encoding=UTF-8` (the `JAVA_OPTS` default; re-add it if
  you override `JAVA_OPTS`).
