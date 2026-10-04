# Quick Start

Run a skill benchmark in Docker in three steps. The example (`eval-probe-pass`) is
self-contained: both the judge and the harness talk to a local llama-server, so no API keys.

## 1. What you need

- **Docker** (with the Compose plugin) and **JDK 21** (to build the jar).
- **A local model server (llama-server)** on the host at `:8080` — the judge and the harness use it.
  Start it first: see [docs/02-benchmark.md](docs/02-benchmark.md#start-llama-server).

## 2. What files you provide

Three things — a config, a dataset, and the skill under test. All three already exist for this
example; each field is documented in one reference file:

- **Config** — `example/configs-examples/skillbench.yaml` — what to run (skill, dataset, judge, harness).
  Reference: [config.schema.yaml](example/config.schema.yaml).
- **Dataset** — `example/datasets-examples/eval-probe-pass.json` — the cases the judge scores.
  Reference: [dataset.schema.jsonc](example/dataset.schema.jsonc).
- **Skill** — `.agents/skills/eval-probe-pass/SKILL.md` — the skill itself.

## 3. Run

The `./skillbench.sh` wrapper runs everything in Docker (mounts and host networking are preset in
`docker-compose.yml`). The first run builds the jar and image automatically.

Benchmark:

```bash
./skillbench.sh run -c /work/skillbench.yaml
```

Autotune (iteratively fix a skill until it passes):

```bash
./skillbench.sh tune -c /work/date-normalizer.yaml
```

Configs live in `example/configs-examples/` (mounted at `/work`) — pass any of them to `-c`.
Results: scores in `example/configs-examples/result/`, logs in `example/configs-examples/logs/`.

A skill that calls the network can be benched fully offline: put a `mocks` section into its
dataset and the container intercepts and answers its HTTP/HTTPS itself (working example —
`./skillbench.sh run -c /work/swapi-person.yaml`; see
[02-benchmark.md](docs/02-benchmark.md#offline-mocks)).

To run your own skill: drop `<name>/SKILL.md` into `.agents/skills/`, a `<name>.json` dataset into
`example/datasets-examples/`, and a `<name>.yaml` config into `example/configs-examples/`, then
`./skillbench.sh run -c /work/<name>.yaml`.
