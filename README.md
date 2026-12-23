# SkillBench

A bench for running skills. The executor (harness) that runs a skill is an agent CLI —
**opencode**, **claude-code**, **pi** or **cursor**; the judge/tuner (orchestrator) is
direct over HTTP (**anthropic-api** / **openai-api**) or an agent CLI for local testing.
The core is a JVM application (Kotlin): it invokes the executor, judges the result, and
assembles a report. A dataset can carry `mocks` — then the skill's own network calls are
intercepted and answered offline (see [02-benchmark.md](docs/02-benchmark.md#offline-mocks)).

Capabilities:
- Run a skill benchmark — check that a skill works against a given dataset.
- Run autotune — iteratively adjust a skill until it matches the dataset it is tested against.

**New here? Start with [QUICKSTART.md](QUICKSTART.md).**

| Topic                                                      |
|:-----------------------------------------------------------|
| [Quick start](QUICKSTART.md)                               |
| [Build and run th e Docker image](docs/01-docker-image.md) |
| [Run a benchmark](docs/02-benchmark.md)                    |
| [Run autotune](docs/03-autotune.md)                        |
| [Debugging the container](docs/04-container-debug.md)      |
