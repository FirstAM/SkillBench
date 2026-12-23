# Codex Proxy

Run [Claude Code, OpenCode or Pi](../example/configs-examples/codex-proxy.yaml) with your Codex login.

## Start

Run from the repository root. By default the proxy uses your usual Codex profile
(`CODEX_HOME` if set, otherwise `~/.codex`). If needed, run `codex login` first.
Proxy threads may appear in the desktop app when it uses the same profile.

Use the same Codex CLI as the proxy. The proxy prints its executable path at
startup and on macOS prefers the copy bundled with ChatGPT. Set `CODEX_BIN`
to the desired executable path to choose it explicitly.

Run one API per process.
For the [comparison example](../example/configs-examples/codex-proxy.yaml), run both commands in separate terminals.

```bash
# Claude Code (default)
./gradlew :codex-proxy:run --args="anthropic 8091"

# OpenCode, Pi and the judge
./gradlew :codex-proxy:run --args="openai 8092"
```

The proxy listens on all interfaces without authentication. For local access only, prefix the command with `CODEX_PROXY_HOST=127.0.0.1`.

### Separate Codex profile

Add `--isolated-home` to use `.codex-proxy/home` for either API, both backends,
model discovery and limit checks. This overrides inherited `CODEX_HOME` and
`CODEX_SQLITE_HOME` for child processes. If you already signed in there, skip
the login step. The proxy keeps both profiles in place.

Before the first login, exclude this directory from folder sync. Git ignores it.
It can contain credentials and conversation history.

```bash
mkdir -p -m 700 .codex-proxy/home
CODEX_HOME="$PWD/.codex-proxy/home" "${CODEX_BIN:-codex}" login
CODEX_HOME="$PWD/.codex-proxy/home" "${CODEX_BIN:-codex}" login status
```

```bash
./gradlew :codex-proxy:run --args="openai 8092 --isolated-home"
./gradlew :codex-proxy:run --args="anthropic 8091 --isolated-home"
```

## Local OpenCode check

Start the OpenAI API on port 8092. In another terminal, from the repository root,
run the following commands. The [example provider](opencode.example.json) applies
only to this invocation. Adjust both model selections and the model key in the
example if the listed models differ for your account.

```bash
curl http://127.0.0.1:8092/health
curl http://127.0.0.1:8092/v1/models
OPENCODE_CONFIG="$PWD/codex-proxy/opencode.example.json" opencode run "Reply with OK"
```

Omit `run "Reply with OK"` to open an interactive session.

### OpenCode with browser tools

These configs set both the main and small models. They enable text, image and
PDF input, so OpenCode can forward screenshots returned by a browser tool. Keep
the tool itself configured on the OpenCode machine.

| Config | Adapter | Base URL |
|---|---|---|
| [Anthropic](opencode.anthropic.example.json) | `@ai-sdk/anthropic` | `http://127.0.0.1:8091/v1` |
| [OpenAI](opencode.example.json) | `@ai-sdk/openai-compatible` | `http://127.0.0.1:8092/v1` |
| [Anthropic over SSH](opencode.remote.example.json) | `@ai-sdk/anthropic` | `http://127.0.0.1:18091/v1` |

For `/v1/messages`, start the proxy on the Codex machine from the repository root.

```bash
CODEX_PROXY_HOST=127.0.0.1 ./gradlew :codex-proxy:run --args="anthropic 8091 app-server"
```

On the same machine, open another terminal and run

```bash
OPENCODE_CONFIG="$PWD/codex-proxy/opencode.anthropic.example.json" opencode
```

On a second laptop, replace `user@host` with the SSH destination and keep this tunnel open.

```bash
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:18091:127.0.0.1:8091 user@host
```

In another terminal on that laptop, use the remote config from this repository.
If you copy the JSON file elsewhere, adjust `OPENCODE_CONFIG` to its absolute path.

```bash
curl -fsS http://127.0.0.1:18091/health
OPENCODE_CONFIG="$PWD/codex-proxy/opencode.remote.example.json" opencode
```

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
- By default logs show up to 48 characters of the latest user message and the answer. These previews can contain sensitive text.
- Use `CODEX_PROXY_DEBUG=true ./gradlew :codex-proxy:run` to log full instructions, conversation history, the delta sent on a continuation and the response. This includes tool arguments and results.

## Large requests and RPC errors

With `app-server`, the proxy separates attachments before serializing the prompt.
This works for Anthropic messages (including nested tool results), OpenAI Chat
Completions and Responses. The HTTP client still sends its full history.

- Images travel as native Codex image inputs. On a continued thread only new
  images are attached. Images still count toward model and transport limits.
- Inline documents and files, user text over 65,536 UTF-16 units, and large
  tool results are replaced by stable IDs. Tool blocks of at least 1,024 units
  share a 65,536-unit inline budget. Smaller results stay inline.
- Codex uses the experimental [dynamic tool](https://learn.chatgpt.com/docs/app-server/#dynamic-tool-calls-experimental)
  `proxy_read_attachment` to search or read up to 8,192 units per call. The proxy
  answers only for the current thread and turn. Reads can consume additional
  tokens. UTF-8 files are decoded. PDFs can be read by page. Other binary
  data is available as base64 slices without archive unpacking.
- The proxy keeps file data in memory for the request. It rebuilds the lookup
  from the harness history after a restart. Codex may persist images and excerpts
  it received. Client paths and provider file IDs cannot supply file contents.
  When OpenCode truncates a tool result locally, its own tools must read the
  remaining data on the client.

This requires a Codex CLI with dynamic tool support. The updated developer
instructions change the context key, so existing sessions can start a fresh
thread once. `exec` retains inline input. HTTP body and model context limits
still apply.

### Reading a PDF

Use the default `app-server` backend and a model that supports images for scans.
Gradle downloads Apache PDFBox. No separate PDF viewer or OCR program is required.
For an existing OpenCode config, set `"attachment": true` and include `"pdf"`
alongside `"text"` and `"image"` in `modalities.input`. With the Anthropic proxy running:

```bash
OPENCODE_CONFIG="$PWD/codex-proxy/opencode.anthropic.example.json" \
  opencode run "Summarize page 2 and describe the chart" --file ./report.pdf
```

The proxy replaces the inline PDF with an ID. The model calls
`proxy_read_attachment` with that ID, a one-based `page` and `offset` starting at 0.
The result includes the page number and total pages. Search and offsets are
page-local. A page with no extractable text returns a PNG up to 1600 pixels
on its longest side. The model can also request `asImage=true` to see diagrams
on text pages. These images consume vision tokens. Supply an unlocked PDF
that permits extraction. The proxy does not fetch files by URL or provider ID.

### Oversized text fallback

Codex CLI 0.179.0 limits the combined text in one `turn/start` to 1,048,576 characters.
If Codex returns `-32602` with `input_error_code=input_too_large`, the proxy logs
the actual size and limit, appends the full prompt as a user message with
`thread/inject_items`, then starts one short turn in the same thread with the
original output schema and reasoning effort. Other parameter errors do not trigger this path.
The model context limit still applies. Codex may compact history or reject the request.

The proxy invalidates the previous checkpoint before appending because injection
can change history even if the turn fails. A successful turn saves a new checkpoint.
After an interrupted fallback, the harness can resend its history in the same session.

RPC failures include the method, code and up to 512 characters of the first message
line, with likely credentials and response bodies filtered out. If injection is
unsupported, non-streaming requests receive HTTP 413 with both errors. An open
stream receives an error event.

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

## Reading the logs

```text
→ REQUEST session=7c6f57f9588f thread=c721da10 NEW (создан новый тред) context=9f0db4e1
  OpenCode gpt-6.3-astra | tools=9 | messages[received=1 skipped=0 sent=1] | request_id=7f5dd2df
  Prompt: What is 2 + 2?
← RESPONSE session=7c6f57f9588f thread=c721da10 context=9f0db4e1 | 200 OK | 840ms | tokens=125 (in=100 out=25 cached=30 reasoning_tokens=8) | text=4 | request_id=7f5dd2df
```

Match the request (`→`) and response (`←`) by `request_id`. It appears at the end
of the line before `Prompt` and at the end of each response, error or compaction
line. A harness may send multiple
HTTP calls for one user action. The `session` groups those calls. The `context`
selects a checkpoint within that session. The `thread` shows the last eight
characters of the Codex thread UUID. Find the full ID in the checkpoint or DEBUG log.

The request block appears once the thread is known. `NEW` means the proxy created a new thread.
`REUSED` continues a thread in memory and `RESTORED` resumes a saved thread.
`ISOLATED` means the session is missing or the context is busy.
Parallel calls can appear out of order. For example, `since=7f5dd2df changed=system,tools:0→9`
means that the system prompt and tool count changed since that request.
`COMPACTION` reports a Codex context compaction during the turn.

Tool results appear as `[tool result]`. Each response fits in one log entry
with the status, elapsed time, token counts when available, and a `text=` preview.
A tool-only response shows `calls=` with up to three tool names and omits `text=`.

The example includes 30 cached tokens in the 100 input tokens and 8 reasoning
tokens in the 25 output tokens. The proxy shows `cached` and `reasoning_tokens`
only when positive. The `reasoning` setting at startup and in `/status` shows
the configured effort level, such as `high` or `default`.

## Where sessions live

Send the full history on every request. With `app-server`, the proxy recognizes
`X-Claude-Code-Session-Id`, `X-OpenCode-Session-Id` and Pi’s `session_id`.

The proxy sends its rules, the harness system prompt, tool definitions and output settings
as `developerInstructions` on `thread/start` and `thread/resume`. It leaves Codex's
`baseInstructions` unchanged. The turn input contains conversation data, including
tool results. In `exec` mode the instructions and conversation share one stdin prompt.

New persistent threads get a title from the first words of the latest user text.
Naming does not start a model turn. Resuming a thread keeps its existing title.
Older desktop threads stay in their original profile. When the proxy cannot
resume one of those threads it starts a new one with the supplied history.

[ThreadManager](src/main/kotlin/skillbench/proxy/application/ThreadManager.kt) reuses a thread
when the session, protocol, model, tools, settings and prior messages match.
[ConversationHistory](src/main/kotlin/skillbench/proxy/api/ConversationHistory.kt) checks the prefix
including the last assistant reply. For example, `messages[received=9 skipped=6 sent=3]` means Codex
already saw the first six items and received only the last three. Counts exclude
system and developer messages moved into thread instructions.

After every successful session turn, [FileSessionStore](src/main/kotlin/skillbench/proxy/infrastructure/FileSessionStore.kt)
atomically replaces one checkpoint in `.codex-proxy/sessions/<session>/contexts/<context>.json`.
Use the short IDs from the log. Each file includes the thread ID, model, number of
tools, message count including the last answer, and save time (`savedAtMillis`).
Old flat files remain available. On the next matching request the proxy reads them
if needed and writes updates to the new location.
Gradle sets the working directory to the project root. For a direct launch, use the same
working directory. Git ignores the cache. Codex stores its history in the selected profile. The proxy
stores IDs, a history fingerprint, item count and timestamp. Disk errors log a warning
and leave the live session usable.

The proxy keeps at most 32 idle threads in memory for 10 minutes. After eviction or
restart, it reads only the requested checkpoint. If the history matches and Codex
confirms the last completed turn, the proxy resumes the thread (`RESTORED`).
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

The gauge estimates the share of the weekly Codex limit used through this proxy.
The `/usage/data` response reports this share in `limit.estimatedPercent` and the reset time
in `limit.resetsAt`. An unmeasurable share is null. The proxy samples the account counter
around requests. Each observed percentage point is shared between overlapping
requests in proportion to their tokens. This estimate can include other activity
on the account or miss delayed counter updates. A dash means no measurable change.
Without a weekly limit the chart covers the last seven days.

Both proxy processes share daily records in `.codex-proxy/usage/history/`.
The dashboard includes successful requests with reported usage since this feature
was installed. Records contain token counts, time, model, detected harness, a short
session hash when available, and counter samples. Older lifetime totals have no dates.
Use separate working directories for different Codex accounts.

Find `session=...` in the proxy log to read the session total and its contexts.

```bash
session=7c6f57f9588f
cat ".codex-proxy/sessions/$session/usage.json"
ls ".codex-proxy/sessions/$session/contexts/"
```

The proxy keeps one file per hashed session ID across models, thread changes and restarts.
Cached input and reasoning are already included in input and output. Requests without
a unique session header are grouped separately in the UI. No prompts are stored here.

Response `usage` covers the current request, including in-turn compaction reported by Codex.
For streaming Chat Completions set `"stream_options":{"include_usage":true}`.
Missing measurements are skipped on disk. Anthropic falls back to zeros, OpenAI to
null or omitted usage. After a counter reset or an old checkpoint without totals,
only the last reported model call can be attributed reliably.
