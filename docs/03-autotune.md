# Running autotune

Autotune is the `tune` command: it iteratively edits the skill and reruns the bench until it
passes (or the iteration limit runs out). Prerequisites are the same as the benchmark — see
[02-benchmark.md](02-benchmark.md).

The config must set `skill_path` — the `SKILL.md` the tuner edits (e.g.
`example/configs-examples/date-normalizer.yaml`).

In Docker:

```bash
./skillbench.sh tune -c /work/date-normalizer.yaml
```

Locally: the example configs are Docker-oriented (`/data`, `/work`, `host.docker.internal`) —
for a jar run make a local copy with `localhost` URLs and host paths, then:

```bash
java -jar app/skillbench.jar tune -c <your-local-config>.yaml
```

The tuner edits `SKILL.md` in place under `.agents/skills/`, so changes are visible on the host.
Per-iteration snapshots are saved next to the session logs: `logs/<skill>-<ts>/SKILL.iterN.md`.

Point the config at a skill that does **not** pass yet; a skill that already passes finishes
with zero iterations (to see the loop in action, degrade the skill's SKILL.md and rerun).
