# Running a benchmark

A benchmark runs a skill against a dataset and scores it with the judge.

## Start llama-server

For the default Docker example, start the local model server on `:8080`.
For Codex, skip this step and see [Compare harnesses with Codex](#compare-harnesses-with-codex).

```bash
llama-server -m ~/models/gemma-4-12B-it-qat-UD-Q4_K_XL.gguf \
  --alias gemma-4-12B-it-qat-UD-Q4_K_XL \
  --host 127.0.0.1 --port 8080 \
  --ctx-size 0 -ub 2048 -b 2048 -ngl 99 -fa on -np 1 \
  --jinja --chat-template-kwargs '{"preserve_thinking":true}'
```

If the model is not local yet, fetch it on first start: `llama-server -hf unsloth/gemma-4-12B-it-qat-GGUF:UD-Q4_K_XL`.

## In Docker (recommended)

The `./skillbench.sh` wrapper runs the bench in a container; mounts and host networking are preset in
`docker-compose.yml`, and the first run builds the jar and image ([01-docker-image.md](01-docker-image.md)).

```bash
./skillbench.sh run -c /work/skillbench.yaml
```

- Configs live in `example/configs-examples/` (mounted at `/work`); datasets in `example/datasets-examples/`
  (at `/data`, referenced from the config as `/data/<file>.json`). Pass any config to `-c`.
- Results land on the host: `example/configs-examples/result/<...>.json` and `example/configs-examples/logs/<...>/`.
- `skillbench.yaml` is the Docker config (container paths + `host.docker.internal`); its judge and
  harness both use the local llama-server, so it needs no API keys.

## Offline mocks

If the dataset has a `mocks` section (format: [dataset.schema.jsonc](../example/dataset.schema.jsonc)),
the container intercepts ALL outbound HTTP/HTTPS of the run (mitmproxy + iptables, the mechanism
proven in [docker/capture](../docker/capture/README.md)): the first matching rule answers the
request, unmocked requests get HTTP 599 and never leave the container. Traffic to the model server
(port 8080) is untouched. Requires `cap_add: NET_ADMIN` (already set in `docker-compose.yml`).

Working example — the `swapi-person` skill curls swapi.dev, the dataset mocks it, the whole
run is offline:

```bash
./skillbench.sh run -c /work/swapi-person.yaml
```

Every intercepted request is logged to `logs/captured-requests.jsonl` (matched true/false) —
use it to verify nothing real leaked and to find calls that still need a mock.

### How it works

The container starts as root; `docker/entrypoint.sh` does all the wiring before the jar runs:

```
container (root, cap NET_ADMIN)
│
│ 1. config from -c ──▶ its `dataset:` ──▶ dataset has "mocks"?
│         no ──▶ setpriv → skillbench → java (a plain run, nothing below happens)
│         yes ▼
│ 2. mitmdump :8081  — transparent proxy, uid mitmuser, offline addon mock_addon.py
│ 3. its CA ──▶ system store + NODE_EXTRA_CA_CERTS / SSL_CERT_FILE / CURL_CA_BUNDLE
│    (clients trust the fake certs — we built the image, the client set is known)
│ 4. iptables nat OUTPUT:  uid mitmuser → RETURN        (no self-loop)
│                          tcp dport 80,443 → :8081     (everything else untouched,
│                                                        incl. model traffic on :8080)
│ 5. setpriv → skillbench → java -jar skillbench.jar
│
▼ during the run
jar → harness (opencode/…) → skill → curl https://swapi.dev/…
                                        │  redirected by iptables
                                        ▼
                              mitmproxy + mock_addon.py
                              first matching mocks rule?
                              yes ▼                 no ▼
                        canned response          HTTP 599 (never forwarded)
                              └──── requests.jsonl ────┘
                                        │ after the run
                                        ▼
                          logs/captured-requests.jsonl
```

### The setup phase in plain words

The problem: a skill may call the network with any tool (curl, python, node — unknown upfront),
over HTTPS, to any host — and we want every such call answered from the dataset, offline, without
changing the skill. Step by step:

1. **Read the mocks.** The entrypoint takes the config passed via `-c`, reads its `dataset:`
   path and pulls the `mocks` array out of the dataset into a temp file. No `mocks` there →
   everything below is skipped and the run is a plain one.

2. **Start the interceptor.** `mitmdump` (the console mitmproxy) starts in *transparent* mode:
   unlike a regular proxy, clients don't need to know about it — it simply accepts whatever TCP
   connection lands on its port and answers as if it were the real site. It runs under a
   dedicated user `mitmuser` — this matters in step 4. Its addon (`mock_addon.py`) holds the
   rules: first matching rule → canned response; no match → HTTP 599, nothing is forwarded.

3. **Make HTTPS trust it.** TLS exists precisely to prevent a man-in-the-middle, so every client
   would normally reject mitmproxy's on-the-fly certificates. On first start mitmproxy generates
   its own CA; the entrypoint installs that CA everywhere a client could look for trusted roots:
   the system store (curl, wget and most tools), `NODE_EXTRA_CA_CERTS` (node ships its own
   bundle), `SSL_CERT_FILE` / `REQUESTS_CA_BUNDLE` (python/openssl). Doing this reliably is only
   possible because it is OUR image: the set of HTTP clients inside is finite and known.

4. **Redirect the traffic.** Two iptables NAT rules turn every outgoing TCP connection to ports
   80/443 into a connection to mitmproxy's port — `curl https://swapi.dev/...` physically cannot
   reach the internet, it lands in the interceptor. Two deliberate exclusions:
   - packets *from mitmproxy itself* (matched by `uid mitmuser` — the reason it runs as a
     separate user) are left alone, otherwise its own traffic would be redirected back into
     itself in an endless loop;
   - only 80/443 are touched, so the agent's traffic to the model server on port 8080
     (`host.docker.internal:8080`) is not affected at all.

5. **Drop root and run.** Root was needed only for iptables and the CA install. The bench itself
   (java, the agent CLI, the skill) runs as the unprivileged `skillbench` user via `setpriv` —
   exactly like a run without mocks.

Key properties:

- **Client-agnostic.** Interception is at the network level (iptables) + trust is at the CA
  level, so curl/python/node — whatever the skill uses — is captured without knowing it upfront.
- **Fully offline.** An unmatched request is answered with 599 by the addon, never forwarded
  upstream; only the DNS lookup leaves the container (a socket needs an ip to redirect).
- **The jar knows nothing about mocks.** The `mocks` field is read only by the entrypoint;
  the bench itself is unchanged, and a dataset without `mocks` runs exactly as before.
- **Rules are ordered.** The first matching rule wins — put specific matches (e.g. the Luke
  search) above catch-alls (e.g. "any people search → empty results").

## Locally with the jar (dev)

For a quick loop without Docker, run the jar directly against a **local** config (relative paths +
`localhost`) — not `skillbench.yaml`, which is Docker-only:

```bash
./gradlew jar
java -jar app/skillbench.jar run -c example/configs-examples/eval-probe-pass.yaml
```

In this config the judge talks to claude-proxy on `localhost:8090` — start it
(`./gradlew :claude-proxy:run`), or point `orchestrator.options.base_url` at the llama-server
(`http://localhost:8080/v1`) to judge with the local model directly.

## Compare harnesses with Codex

The [local example](../example/configs-examples/codex-proxy.yaml) runs Claude Code, OpenCode
and Pi against the same model. It also uses Codex as the judge. You can change the judge
independently. Install the three clients or remove unused entries from `harnesses`.

First [sign in to Codex](../codex-proxy/README.md#start).
Each proxy serves one API family. For the example,
run the following commands in separate terminals from the project root.

```bash
./gradlew :codex-proxy:run --args="anthropic 8091"
./gradlew :codex-proxy:run --args="openai 8092"
```

The default backend starts one `codex app-server` process on the first request.
It [reuses threads](../codex-proxy/README.md#where-sessions-live) for matching harness sessions,
sending only new messages to Codex after verifying the conversation prefix.
Each client still sends its full history. Requests without a session ID use independent threads.
After a restart, the first request for a session checks its disk checkpoint and the last
completed Codex turn. If either check fails, the proxy sends the full history to a new thread.

To choose the API family, backend and reasoning effort in the terminal:

```bash
./gradlew --console=plain :codex-proxy:run --args="--interactive"
```

Type a listed value or press Enter to keep the default. Use `/status`, `/reasoning high`
or `/reasoning default` while the proxy is running. Changes apply to subsequent turns.
The default leaves effort selection to Codex. Supported levels depend on the model.

For an unattended run, pass a backend and an optional effort:

```bash
./gradlew :codex-proxy:run --args="app-server --reasoning=high"
./gradlew :codex-proxy:run --args="exec"
```

These arguments override `CODEX_PROXY_BACKEND` and `CODEX_PROXY_REASONING`.
The `exec` backend launches a fresh `codex exec --ignore-user-config` for every request.
Both backends use your regular Codex profile by default. Add `--isolated-home`
to both commands to use the [separate project profile](../codex-proxy/README.md#separate-codex-profile)
in `.codex-proxy/home`. The app server reads configuration from the selected profile.

The proxy logs the selected executable at startup. A nonblank `CODEX_BIN` takes priority.
Otherwise, on macOS it uses the executable bundled with ChatGPT in `/Applications` when
available. On other platforms or when the bundled executable is missing or not executable,
it runs `codex` from `PATH`.

The proxy logs a request ID, route, model, prompt length, tool count, streaming mode,
HTTP status, elapsed time, answer length and requested tool names. Failures include
a short reason and the CLI exit code when available.

Default logs preview up to 200 characters of user and assistant text. These previews
can contain secrets. For full instructions, conversation history, tool arguments,
results and responses, run `CODEX_PROXY_DEBUG=true ./gradlew :codex-proxy:run`.
Restart without the variable to return to short previews.

In another terminal, check both servers and run the benchmark.

```bash
curl http://127.0.0.1:8091/health
curl http://127.0.0.1:8092/health
./gradlew :jar
java -jar app/skillbench.jar run -c example/configs-examples/codex-proxy.yaml
```

Use a model available to your Codex account. The proxy reads `model` on each request.
The `codex/` prefix in OpenCode and Pi selects a local provider. Claude Code takes the bare ID.
To use a client's own account, omit its `base_url` and select a model from its native provider.
Cursor only supports its own backend.

| Client | Protocol | Path |
| --- | --- | --- |
| Claude Code | Anthropic Messages | `/v1/messages` |
| OpenCode | OpenAI Chat Completions | `/v1/chat/completions` |
| Pi | OpenAI Responses | `/responses` or `/v1/responses` |

Without arguments the proxy serves `anthropic` on port 8091. The `openai` mode serves
Chat Completions and Responses. The port argument overrides `CODEX_PROXY_PORT`.
The old `both` mode is unavailable in codex-proxy.
The server binds to `0.0.0.0` by default and ignores authentication headers. Anyone who
can reach the proxy can use your Codex quota. Set `CODEX_PROXY_HOST=127.0.0.1` for local use only.

Both backends use a temporary working directory, read-only sandbox and disabled shell tools.
The conversation, tool definitions and results go to Codex.
The harness executes the requested tools with its own permissions. Only run trusted benchmarks.
The CLI adds its own instructions, so these runs measure the combined harness and Codex behavior.

The proxy supports text and named function calls with complete history. It sends server-sent
events after Codex returns the structured turn. Token counters are placeholders (zero).
Token limits and sampling settings are ignored. Client output schemas are prompt instructions.
Codex stores session history. The proxy writes a checkpoint after each successful session
turn and restores it on demand for up to 24 hours. A CLI call times out after 300 seconds.
