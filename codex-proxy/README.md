# Codex Proxy

Run [Claude Code, OpenCode or Pi](../example/configs-examples/codex-proxy.yaml) with your Codex login.

## Start

Sign in with `codex login` if needed. Run one API per process from the repository root.
For the [comparison example](../example/configs-examples/codex-proxy.yaml), run both commands in separate terminals.

```bash
# Claude Code (default)
./gradlew :codex-proxy:run --args="anthropic 8091"

# OpenCode, Pi and the judge
./gradlew :codex-proxy:run --args="openai 8092"
```

The proxy listens on all interfaces without authentication. For local access only, prefix the command with `CODEX_PROXY_HOST=127.0.0.1`.

## Try it

With the Anthropic proxy running, check for `ok` and send a prompt. Pick a model available to your account.

```bash
curl http://127.0.0.1:8091/health
curl http://127.0.0.1:8091/v1/models

curl http://127.0.0.1:8091/v1/messages \
  -H 'Content-Type: application/json' \
  -d '{"model":"gpt-6.2-sol","max_tokens":64,"messages":[{"role":"user","content":"What is 2+2?"}]}'
```

Both APIs return all visible Codex models at `GET /v1/models`. Pick an ID from `data[].id`.
Use port 8092 for the OpenAI example. Listing models does not start a conversation.
In `exec` mode the proxy starts an app-server on demand for model and limit lookups.
Codex omits creation dates, so the proxy uses the Unix epoch for those fields.

## Options

```bash
./gradlew --console=plain :codex-proxy:run --args="--interactive"
```

- `app-server` (default) reuses one Codex process and continues matching conversations.
- `exec` starts a new Codex process per request.
- Use `/reasoning high` to change reasoning effort, `/reasoning default` to reset it and `/status` to check it.
- Start with `CODEX_PROXY_DEBUG=true ./gradlew :codex-proxy:run` to log full prompts and responses. These may contain secrets.

## Streaming and timeouts

The proxy allows 300 seconds per request, including time in the queue and Codex
compaction. Set a positive number of seconds to change it for either backend.

```bash
CODEX_PROXY_TIMEOUT_SECONDS=120 ./gradlew :codex-proxy:run --args="anthropic 8091"
```

With `stream=true`, the proxy opens the event stream immediately after validation.
While waiting, it sends an Anthropic `ping` or an OpenAI SSE comment every 10 seconds.
The answer still arrives after Codex finishes the turn. Keep-alives do not extend
the deadline. On timeout, the proxy interrupts the turn or stops the exec process.
An open stream ends with an error event. A non-streaming request gets HTTP 504.

## Where sessions live

Send the full history on every request. With `app-server`, the proxy recognizes
`X-Claude-Code-Session-Id`, `X-OpenCode-Session-Id` and Pi’s `session_id`.

The proxy sends its rules, the harness system prompt, tool definitions and output settings
as `developerInstructions` on `thread/start` and `thread/resume`. It leaves Codex's
`baseInstructions` unchanged. The turn input contains conversation data, including
tool results. In `exec` mode the instructions and conversation share one stdin prompt.

[ThreadManager](src/main/kotlin/skillbench/proxy/application/ThreadManager.kt) reuses a thread
when the session, protocol, model, tools, settings and prior messages match.
[ConversationHistory](src/main/kotlin/skillbench/proxy/api/ConversationHistory.kt) checks the prefix
including the last assistant reply. For example, `thread=reused messages=7..9/9` means Codex
already saw the first six items and received only the last three. Counts exclude
system and developer messages moved into thread instructions.

After every successful session turn, [FileSessionStore](src/main/kotlin/skillbench/proxy/infrastructure/FileSessionStore.kt)
atomically replaces one checkpoint in `.codex-proxy/sessions/` at the project root.
Gradle sets the working directory to the project root. For a direct launch, use the same
working directory. Git ignores the cache. Codex stores the conversation in its own home directory. The proxy
stores IDs, a history fingerprint, item count and timestamp. Disk errors log a warning
and leave the live session usable.

The proxy keeps at most 32 idle threads in memory for 10 minutes. After eviction or
restart, it reads only the requested checkpoint. If the history matches and Codex
confirms the last completed turn, the proxy resumes the thread (`thread=restored`).
After 24 hours checkpoints are ignored. This expiry does not delete Codex history.

Missing or ambiguous IDs, a busy thread, changed history or a failed resume use a fresh
thread with full context. Requests without an ID and isolated concurrent turns stay ephemeral.
If the client replaces old messages with a summary, the proxy starts a new thread with
the summary and the remaining messages, even when the session ID stays the same.

## Token usage

Open [Usage](http://127.0.0.1:8091/usage) or [Demo](http://127.0.0.1:8091/usage/demo).
The [UI module](../codex-proxy-ui) starts with the API on the same host and port.
Use port 8092 for the OpenAI example. Anyone with access to the proxy can view
the statistics. Demo data is static and never queries your account.

The gauge shows the account's weekly Codex limit. The proxy samples the counter
around requests. Each observed percentage point is shared between overlapping
requests in proportion to their tokens. This estimate can include other activity
on the account or miss delayed counter updates. A dash means no measurable change.
Without a weekly limit the chart covers the last seven days.

Both proxy processes share daily records in `.codex-proxy/usage/history/`.
The dashboard includes successful requests with reported usage since this feature
was installed. Records contain token counts, time, model, detected harness, a short
session hash when available, and counter samples. Older lifetime totals have no dates.
Use separate working directories for different Codex accounts.

Find `session=...` in the proxy log and use that prefix to read the session total.

```bash
prefix=abc123def456  # replace with the session prefix from the log
cat .codex-proxy/usage/"$prefix"*.json
```

The proxy keeps one file per hashed session ID across models, thread changes and restarts.
Cached input and reasoning are already included in input and output. Requests without
a unique session header are grouped separately in the UI. No prompts are stored here.

Response `usage` covers the current request, including in-turn compaction reported by Codex.
For streaming Chat Completions set `"stream_options":{"include_usage":true}`.
Missing measurements are skipped on disk. Anthropic falls back to zeros, OpenAI to
null or omitted usage. After a counter reset or an old checkpoint without totals,
only the last reported model call can be attributed reliably.
