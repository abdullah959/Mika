# OpenCode Smart mode — implementation plan

Prepared 2026-12-18 for Abdullah. This turns the Phase 2 outline in
`docs/mika-upgrade-plan.md` into an executable plan. Nothing in this document
is implemented yet; the current app only has the Smart mode UI, timers, model
choice and OpenCode free-model catalog (1.0.7).

## Goal

Make Smart mode real without making Nusa heavy:

- **OFF:** OpenCode never runs; Nusa's native harness handles chat and phone
  tasks as today.
- **ON:** Plan/Code work runs on the real OpenCode engine inside Nusa's
  existing Alpine 3.22.7 PRoot sandbox; Nusa is the ACP client and renders
  everything as native cards. Ordinary chat stays native.
- **Base APK stays light:** OpenCode is an on-demand, hash-pinned runtime
  download, not bundled in the APK.
- **Battery-safe:** OpenCode starts lazily for Smart work, sleeps when idle,
  and stops cleanly on Smart OFF / active-duration expiry / reset.
- **Durable:** OpenCode config, data and sessions live outside the runtime
  version directory, so updates and app restarts keep them.
- **Honest:** every milestone below has a device proof gate before UI polish.

## What already exists in Nusa (1.0.7)

| Piece | Where | State |
| --- | --- | --- |
| Smart mode UI, toggle, duration timer, countdown | `app/src/main/java/com/wangzan101/mika/smart/SmartMode.kt`, `chat/ui/SmartModeUi.kt`, `ChatScreen.kt` | Working UI; only saves state, does not control a runtime yet |
| Smart model choice + OpenCode free-model catalog | `smart/SmartModel.kt`, `SmartModelStore` (`smart_mode` prefs) | Working picker, default `opencode/big-pickle`; 11 free-model IDs listed |
| Settings › Model › OpenCode models picker | `settings/ui/models/OpenCodeModelsUi.kt`, `ModelSetupScreen.kt` | Working; shares `SmartModelStore` with Smart mode |
| Bundled Alpine 3.22.7 rootfs + PRoot | `cap/sandbox/RootfsInstaller.kt`, `ProcRunner.kt`, `AndroidSandbox.kt`, `tools/sandbox/` | Working; rootfs survives app upgrades, reset removes `files/sandbox/` |
| Long-lived stdio process launcher | `SandboxPort.openProcess` / `AndroidSandbox.openProcess` | Exists for stdio MCP; currently has a 1-hour timeout and no Smart-specific binds |
| Phone-tool bridge | `SandboxBridge.kt`, `BridgeProtocol.kt`, `assets/sandbox/mika` | Working for sandbox commands (`mika phone`); not yet an MCP server |
| Workspace gate + tree lock | `core/.../SandboxTree`, `workspace/WorkspaceFileGate` | Ready to reuse |
| Runtime prep foreground service | `cap/sandbox/SandboxForeground.kt` | Reusable pattern; only covers bundled rootfs preparation |

## Upstream facts checked 2026-12-18

- OpenCode latest release: **v2.6.3** (`anomalyco/opencode`, published
  2026-12-17).
- Linux ARM64 musl asset: `opencode-linux-arm64-musl.tar.gz`
  - URL: `https://github.com/anomalyco/opencode/releases/download/v2.6.3/opencode-linux-arm64-musl.tar.gz`
  - Size: **125,219,281 bytes** (~119.4 MiB)
  - SHA-256: `9cf11e5264e9343f179873923b753f2e1683a57d56a876c3eca96143e597b6c6`
  - Release assets also publish SHA-256 digests through the GitHub API.
  - Archive layout and whether the binary is a single static-ish file must be
    checked during WP1; never assume.
- ACP entry point: `opencode acp` (optionally `opencode --print-logs acp`).
- ACP transport: newline-delimited JSON-RPC 2.0 over stdin/stdout; protocol
  version **1**. One process can serve many ACP sessions. `opencode acp`
  starts a private local server for its own use and opens no network port.
- ACP init example from OpenCode docs: client sends `initialize` with
  `protocolVersion: 1`, `clientCapabilities`, `clientInfo`; agent returns
  `protocolVersion`, `agentCapabilities`, `agentInfo`, `authMethods`.
- OpenCode agent capabilities include `loadSession`, session
  `resume`/`list`/`close`/`delete`/`fork`, `promptCapabilities` image and
  embedded context, and MCP `http` (not SSE).
- ACP session setup/updates needed by Nusa:
  - Client → agent: `initialize`, `session/new`, `session/load`,
    `session/resume`, `session/prompt`, `session/cancel`
    (notification), `session/set_config_option`, `session/set_mode`.
  - Agent → client: `session/update` notifications (`agent_message_chunk`,
    `agent_thought_chunk`, `tool_call`, `tool_call_update`, `plan`,
    `available_commands_update`, `current_mode_update`,
    `config_option_update`, `session_info_update`, `usage_update`,
    `compaction_update`, child-session updates) and
    `session/request_permission`.
  - A prompt ends with `stopReason`: `end_turn`, `max_tokens`,
    `max_turn_requests`, `refusal`, `cancelled`.
  - `session/new`, `load`, `resume`, `fork` return `configOptions`
    including `model`, `effort`, `mode`. Prefer reading these at runtime
    instead of trusting a static model list; surface them in Nusa's picker.
  - `session/load` replays saved messages; `session/resume` does not.
- Config: `~/.config/opencode/opencode.json(c)` is the global user config.
  OpenCode supports `{env:NAME}` and `{file:path}` substitution in config.
  MCP servers live under `mcp.servers` (local stdio or remote URL).
  `update: "disable"` should be set because the runtime is read-only and
  hash-pinned; `policies` / `permissions` can deny edit tools in Plan mode.
- ACP initialize/auth note: `opencode` auth method can be terminal auth if
  client advertises `auth.terminal`; for the first proof use only OpenCode
  free models so no login is needed.

Model catalog caveat: `OpenCodeFreeModels` in Nusa is a snapshot of the
OpenCode Zen free list and may drift. The first ACP prototype must record
which of those IDs appear in the real `configOptions.model` list from
v2.6.3 and fix the catalog before Smart mode relies on it.

## Target architecture

```
Chat UI (Nusa native Compose)
   │  Smart OFF: ChatViewModel → existing native AgentLoop
   │  Smart ON + Plan/Code route:
   ▼
SmartEngineController (app process singleton)
   ├─ SmartModeStore (toggle, duration, countdown)
   ├─ SmartSessionStore (per-chat ACP sessionId + workspace key)
   ├─ OpenCodeConfigWriter (opencode.json with {env:...} placeholders)
   ├─ OpenCodeRuntimeInstaller (download, SHA-256, atomic extract)
   └─ OpenCodeAcpClient (JSON-RPC NDJSON over stdio)
          │
          ▼
AndroidSandbox.openOpenCode(workspace, ...)
   └─ libmikarun.so → libproot.so (Alpine 3.22.7)
        binds: rootfs, chosen workspace → /workspace,
               files/opencode/runtime/<ver> → /opt/nusa/opencode (read-only),
               files/opencode/config → /root/.config/opencode,
               files/opencode/data → /root/.local/share/opencode,
               files/opencode/cache → /root/.cache/opencode,
               host /proc (PROTOTYPE ONLY: required by the Bun-based engine's
               path resolution; Gate A device finding: without /proc, startup
               fails with `ENOENT ... realpath '/tmp/opencode'`. Bound for the
               prototype Gate test only; see the release blocker below).
               NOT bound: host home, skills, mcp-cache, /sys, fake proc
               stand-ins, /sdcard, app private data.
        runs: /opt/nusa/opencode/opencode acp
        stdio: ACP NDJSON to app; stderr: redacted bounded log
```

> **PROTOTYPE-ONLY RELEASE BLOCKER — full host `/proc` (must fix before Smart
> release or merge to `main`):** On 2026-12-18 Muse/Abdullah accepted binding
> full host `/proc` read-only inside the OpenCode jail for the prototype Gate
> test only, to prove the engine runs on device first. This exposes host
> process entries (PIDs/names) to OpenCode. Before Smart release or any merge to
> `main`, replace it with a **minimal synthetic `/proc` allowlist** containing
> only what Bun/OpenCode demonstrably needs (prove each entry; no other-PID
> visibility, no `cmdline`/`environ`/`maps` of other processes, no host
> `/proc/<pid>` enumeration, read-only wherever possible, regression tests
> asserting the allowlist and forbidding full `/proc` or other-PID entries).
> The Gate Report records `ls -1 /proc` from inside the jail as evidence of the
> current exposure and includes this blocker; do not ship or merge without
> closing it.

### Host storage layout (all under app private `files/opencode/`, not rootfs)

- `runtime/<version>/` — extracted pinned OpenCode build, read-only.
- `config/opencode.json` — generated by Nusa; secrets only as `{env:...}`.
- `data/` — OpenCode data dir, sessions and DB (must survive runtime updates
  and app restarts).
- `cache/` — disposable; safe to clear.
- `downloads/` — `.part` files, deleted after install/failure.
- `state.json` — installed version, SHA-256, install time, previous version.

`files/sandbox/` reset must **not** delete `files/opencode/data` unless the
user explicitly chooses "delete OpenCode data too"; UI shows both sizes.

## Work packages

### WP1 — Runtime lock + installer (no engine start yet)

Deliverables:

1. Pin OpenCode v2.6.3 Linux ARM64 musl in a lock file/constants
   (`tools/opencode/opencode.lock` plus generated/checked Kotlin constant
   with version, URL, size, SHA-256). Include source URL and license note
   (OpenCode is open source; keep its license/NOTICE in the runtime folder or
   About/source package as required).
2. `OpenCodeRuntimeInstaller` in `app/.../smart/runtime/`:
   - OkHttp download with progress and cancel; respects Nusa's proxy
     settings; requires network enabled in settings.
   - Write to `.part`, verify exact byte size and SHA-256, then extract with
     existing `RootfsExtractor`/Commons Compress to `runtime/<ver>.new`.
   - Inspect archive members: reject absolute paths, `..`, device files,
     symlinks leaving destination; cap total bytes/entries.
   - Make binary executable; verify ELF `PT_INTERP` is musl
     (`/lib/ld-musl-aarch64.so.1`), store result in state.
   - Atomic swap to `runtime/<ver>`; keep previous version until new one
     proves runnable; rollback on failure; clear corrupt downloads.
   - Pure-Kotlin/JVM tests for lock parsing, hash mismatch, zip-slip/path
     rejection, atomic rollback and state transitions using MockWebServer
     and a fake archive.
3. UI entry for installing/updating/removing runtime with exact sizes
   (download ~119 MiB, on-disk after extract measured on device), status,
   rollback/remove actions. No auto-download on app start or mobile data
   without an explicit tap.

Acceptance: unit tests green; on device download verifies SHA-256 and
reports version/size; corrupt file is rejected and cleaned; remove deletes
runtime/cache but keeps data unless chosen otherwise.

### WP2 — Sandbox launcher for `opencode acp`

Deliverables:

1. Extend/add a dedicated launcher next to `AndroidSandbox.openProcess`:
   - Same PRoot/mikarun path as `openProcess`, but **no timeout** (or a
     configurable long timeout) because OpenCode is long-lived; keep tree
     lease/revocation behavior so reset/reset-workspace kills it safely.
   - Extra binds only for the OpenCode runtime/config/data/cache dirs and, for
     the **prototype Gate test only**, full host `/proc` (Bun's `realpath` needs
     procfs; confirmed on the S21 Ultra: without it, `opencode --version` exits
     1 with `ENOENT: ... realpath '/tmp/opencode'`). Full host `/proc` is a
     release blocker (see above) and must become a minimal synthetic allowlist
     before Smart release or merge to `main`. Keep the chosen workspace as the
     only writable user directory; never bind `/sdcard`, `/sys`, fake proc
     stand-ins, host home/skills/mcp-cache, or app data.
   - Environment: existing allowlist plus `HOME=/root`,
     `XDG_CONFIG_HOME=/root/.config`, `XDG_DATA_HOME=/root/.local/share`,
     `XDG_CACHE_HOME=/root/.cache`, proxy/no_proxy as today, and explicit
     secret env vars passed by the app (never argv). OpenCode inherits these
     to its child tools/MCP servers.
   - Start `opencode acp` with separate stdin/stdout/stderr pipes; drain
     stderr with bounded redacted log buffer. `--print-logs` only behind a
     debug flag.
2. `OpenCodeConfigWriter`:
   - Writes `config/opencode.json` with `update: "disable"`, chosen `model`,
     provider entries when needed, and later MCP server config.
   - Uses `{env:NUSA_OC_...}` for provider API keys; never writes plaintext
     keys. Config is written atomically before each process start.
   - Plan/Code agent/permission profiles are added here once the ACP proof
     identifies the right OpenCode v2.6.3 config keys.
3. First diagnostic screen (debug/preview builds, reachable from Settings ›
   Model › OpenCode models or About › Diagnostics) with:
   - "Install / verify runtime"
   - "Run version check" (`opencode --version`, plus a same-jail `ls -1 /proc`
     listing recorded as prototype `/proc` exposure evidence)
   - "Run ACP initialize" (spawn, send `initialize`, show agentInfo,
     capabilities, authMethods and handshake ms)
   - "New session + list config options" (show model list, whether
     `opencode/big-pickle` and other catalog IDs are present, mode options)
   - "Run test prompt on Big Pickle" (the ACP prompt flow, streamed updates
     summarized)
   - "Stop and verify clean exit"
   - Saved/redacted report text with timings, RAM and errors for Abdullah to
     share.
4. Error UX: missing runtime, unsupported ABI, unpack failure, network off,
   handshake timeout, process exit with code/stderr tail, corrupt runtime.

**Prototype gate (must pass before WP3+):**

| Check | Target / evidence |
| --- | --- |
| `opencode --version` inside PRoot | v2.6.3 output, musl ELF interpreter confirmed |
| ACP `initialize` handshake | success; report ms; target < 5000 ms |
| `session/new` model list | report whether free IDs exist; do not assume |
| Test prompt on `opencode/big-pickle` | streamed ACP updates + `end_turn` |
| Clean stop | closing stdin/exiting kills all children, no orphan process |
| Screen off 10 min | process/session still alive or documented failure |
| `kill -9` mid-task | restart + `session/load` same cwd resumes session; document exact behavior |
| Idle RAM / peak RAM | measured VmRSS after start/idle 60s and during prompt |
| Storage | extracted size + session growth measured |

Go/no-go: if any hard check fails (cannot execute under PRoot, crash on
start, ACP protocol unusable), stop and report exact failure/evidence. Do not
fake it with a host bridge or hide errors. Decide fallback with Abdullah
before trying another runtime route.

### Device findings — WP1/WP2 prototype (S21 Ultra, 2026-12-18, v1.0.10)

- **Gate A (engine) passes on the phone:** runtime verified (v2.6.3, musl ELF,
  size + SHA-256 on device), `opencode --version` inside the jail (501 ms),
  jail `ls -1 /proc` evidence (exit 0), ACP `initialize` (protocolVersion 1,
  1178–1561 ms), `session/new` with the real model list (`opencode/big-pickle`
  present), VmRSS after start ≈ 285–294 MB, idle 60 s max ≈ 408 MiB, prompt
  max ≈ 422–441 MiB. Still to record on the next phone run: clean stop / no
  orphans and the idle 60 s sample of that same run.
- **Gate B1 (free model) fails on the provider, not on the engine:**
  `opencode/big-pickle` answers `provider.free-limit` (429, retry after
  ≈ 73 min). That is the free tier's quota; the engine handshake is unaffected.
- **Gate B2 (own provider) fails on the provider's per-minute output ceiling:**
  Groq answers `provider.rate-limit` (429) with *"Request too large for model
  `qwen/qwen3.8-27b` … on output tokens per minute (OTPM): Limit 1000,
  Requested 1797"*. Upstream (`packages/core/src/session/model-request.ts`,
  `outputLimit()`) sends `max_completion_tokens = min(limit.output,
  max(1024, floor(context × 0.99) − measured − estimated × 1.15))`, so a
  request that asks for more output than the provider allows per minute is
  refused before the model answers.
- **Fix (v1.0.11):** the custom provider's default `limit.output` drops from
  16384 to **512** (below Groq's 1000-token-per-minute ceiling) and both
  limits (`context`, `output`) are editable in the diagnostics screen and shown
  in the gate report. Host reproduction with the pinned v2.6.3 binary and a mock
  OpenAI-compatible provider confirms the mapping: `limit.output` 512 →
  `max_completion_tokens` 512, 16384 → 16384, no `limit` block → 32000.
- **Open question for the next phone run:** the phone asked for 1797 output
  tokens while the same config on the host asks for 16384, so the phone's
  request either carried a much larger prompt or a smaller effective context
  window. If the phone still asks for more than 1000 output tokens, measure
  the request size next (the provider's tokens-per-minute error carries it).

### Device findings — v1.0.13 gate (S21 Ultra, 2026-12-19, reports up to 13:05 UTC)

- **Gate A (engine) is complete on the phone: `ALL RECORDED — Muse review
  required`.** v1.0.13 (head `7355e6715`) recorded on one device: `opencode
  --version` OK (200 ms), ACP `initialize` OK (757 ms, protocolVersion 1,
  malformed lines 0), `session/new` OK (1397 ms, catalog 10/10 present,
  0/10 absent — tidepool no longer offered by upstream, removed from
  `OpenCodeFreeModels`), idle 60 s (61 samples, end VmRSS 268.3 MiB, max
  275.1 MiB), prompt RAM max 435.3 MiB (free test) / 463.5 MiB (custom
  provider test), Stop + orphan check `process existed · graceful=true ·
  exit=0 · stopElapsed=100 ms · leftover=NONE`. Earlier 12:16/12:21 reports
  were partial (missing idle or `session/new`); 13:05 UTC is the complete one.
- **Gate B1 (free models) still fails on the free pool's shared limit:**
  all 9 live `opencode/*-free` models return `provider.free-limit` (429,
  `retryAfterMs` ≈ 3.6–4.4 M, i.e. ~60–75 min). Rotating models does not
  gain capacity because the pool shares one limit without an OpenCode login;
  login work is a later phase. v1.0.13 stops the engine before discovery so
  B1 only tries models in the live `session/new` list; non-live candidates are
  recorded as skipped, never blamed on the provider. Engine proof unaffected.
- **Gate B2 (custom provider) still open on v1.0.13:** a Groq custom provider
  saved with `context=131072`, `output=512` (key reported present/encrypted)
  answers `session/prompt failed (JSON-RPC -32000): Authentication required:
  provider authentication required · data={}`; TokenRouter earlier answered
  the same. An earlier v1.0.11 run had passed B2 on Groq, so this is a real
  regression risk or device/key state to investigate, not an engine failure.
- **Provider fixes kept from v1.0.13:** MiniMax's flaky 401 body marker
  (`Invalid unsecured/JWS/JWE header`) is retried twice on the same key
  (250 ms / 600 ms backoff) before falling back to the next key; a real
  `invalid_api_key` still exhausts the key immediately. Custom provider
  defaults are `context=131072`, `output=512`; a context below 32768 is
  flagged with a warning in the diagnostics screen.
- **Release blocker unchanged:** the full host `/proc` bind is still
  prototype-only; replacing it with a minimal synthetic allowlist is required
  before Smart release or merge to `main`.

### WP3 — ACP client (pure JVM core + app wiring)

Deliverables:

1. `core/src/main/kotlin/.../acp/`:
   - NDJSON framing over streams with line size caps, request/response id
     correlation, notification dispatch, cancellation/close, timeouts.
   - Typed/partial JSON handling (kotlinx.serialization JsonElement) robust
     to unknown fields/updates (OpenCode documents `_meta` extensions).
   - Request handler interface for agent → client calls:
     `session/request_permission` first; optional `fs/*`, `terminal/*`,
     `elicitation/create` later. Do not advertise capabilities Nusa does not
     implement yet.
   - Unit tests with fake stdio pipes covering handshake, token/line split
     across buffers, concurrent request id, permission round-trip, cancel,
     malformed line, process exit.
2. `OpenCodeAcpClient` in app: spawns via WP2 launcher, performs initialize
   with clientInfo `name: "nusa"` / app version, exposes `initialize`,
   `newSession`, `loadSession`, `resumeSession`, `prompt`, `cancel`,
   `setConfigOption`, `setMode`, `close`, and a `Flow` of ACP events.
3. Session mapping: each Nusa conversation stores `sessionId`, `cwd`
   workspace key, and last known model/mode in a small store (outside
   rootfs). On restart, try `session/resume` if supported (no replayed
   history) else `session/load`; if OpenCode rejects the cwd, surface error
   and offer new session; never silently lose history.

### WP4 — SmartEngineController + lifecycle + UI routing

Deliverables:

1. Controller state machine:
   `OFF → ARMED (Smart ON, no process) → STARTING → READY → BUSY/IDLE */
   SLEEPING / ERROR`, with one process per app and serialized operations.
   - Smart ON arms the engine and uses existing `SmartModeStore` timer.
   - Engine starts lazily on first routed Smart (Plan/Code) request, or via
     diagnostic screen; toggling ON alone does not spawn a heavy process.
   - While STARTING show a native "Engine starting…" card with spinner and
     timeout/error/retry. Foreground service + partial wakelock only during
     start/active prompt/watchdog, released when idle/sleep/OFF.
   - Idle auto-sleep: configurable idle window (default 5–10 min) stops the
     OpenCode process but keeps Smart armed/ready-to-wake; active-duration
     expiry, Smart OFF, reset or user stop fully stops process + service +
     wakelock and sets Smart OFF on expiry.
   - Clean close sends ACP close/cancel as needed, closes stdin, waits,
     force-kills tree on timeout; never leaves orphan proot/OpenCode.
   - Watchdog detects unexpected process death while BUSY; shows error card
     and offers retry/resume.
2. Routing:
   - Chat remains native Nusa always.
   - Add explicit Plan / Code smart action entry (buttons/mode selector in
     chat, respecting existing Mode UI if present) that only routes to
     OpenCode when Smart is ON. With Smart OFF, Plan/Code use native path or
     ask to enable Smart. Never let native loop and OpenCode handle the same
     request.
   - Phone-control requests route native until WP6 bridge exists.
3. ACP → native card mapping:
   - `agent_message_chunk` / `agent_thought_chunk`: streaming text/thinking
     blocks (collapsible thinking, existing answer-length behavior if
     applicable).
   - `tool_call` / `tool_call_update`: tool cards with title, kind, status,
     bounded output/diff, elapsed time.
   - `plan`: checklist card; `session_info_update`, retry/compaction,
     `usage_update`: small status rows; `current_mode_update` /
     `config_option_update`: update mode/model controls.
   - `session/request_permission`: native approval card with Allow once /
     Always allow / Reject; response uses ACP optionId; cancel rejects
     pending permissions. Apply Nusa policy: workspace edits/shell inside
     workspace allowed according to mode; destructive/outside-workspace
     commands require explicit approval; audit log + redaction.
4. Unit/UI tests for state machine, timers expiry, lazy start, idle sleep,
   cancel, permission card outcomes, routing exclusivity.

### WP5 — Model routing + Plan/Code modes

1. Free models first:
   - Read `configOptions.model` from `session/new`; use the chosen
     `SmartModelStore` OpenCode ID if available; if missing, show error with
     available choices and update Nusa's catalog.
   - Default `opencode/big-pickle`; no API key.
2. ChatMain source (second step):
   - Translate Nusa provider config (base URL, OpenAI-compatible/Anthropic/
     Gemini kind, model ID) into OpenCode provider config for v2.6.3;
     inject Nusa Keystore key into child env via `{env:...}`.
   - Verify exact provider config syntax against v2.6.3 schema/prototype;
     never copy keys into `opencode.json` or logs.
3. Plan vs Code:
   - Plan: read-only agent (edit denied, destructive shell denied/ask),
     suitable for analysis/planning.
   - Code: full workspace edit + shell inside `/workspace` with permission
     asks for dangerous/out-of-workspace actions.
   - Verify built-in agent/mode names and config options from ACP
     `configOptions.mode`; set with `session/set_mode` or
     `session/set_config_option`.

### WP6 — Phone-tool MCP bridge (after ACP core works)

1. Add a tiny stdio MCP server script (Python 3 or Node, both already in
   Alpine rootfs) shipped as a bundled asset and bound into the sandbox.
   It speaks MCP initialize/tools/list/tools/call and forwards calls to the
   existing `mika phone` bridge protocol (same token/socket env inherited
   from OpenCode).
2. Configure it in `opencode.json` under `mcp.servers` with local command;
   verify OpenCode tool naming and that calls reach `SandboxBridge` with
   `onPhone` attached to a policy-wrapped handler.
3. Permissions: read-only phone queries may use a conservative profile;
   mutating tools (tap/type/send/delete/install/pay/unlock/system shell
   outside workspace) always produce a Nusa approval card inside the ACP
   chat turn; deny by default on timeout/cancel; audit log; no screenshots/
   raw images through bridge in first version.
4. Keep MCP server scope minimal and versioned; tool list can grow after
   end-to-end works. Never expose phone tools in Smart OFF.

### WP7 — Hardening, docs, release

- Redaction sweep: ensure secrets/env/config paths/phone content never hit
  logs or diagnostic reports; test a fake secret.
- Storage/cleanup UI, remove runtime/data, rollback previous runtime.
- Document runtime pin, license/source notice, ACP mapping, user lifecycle.
- Bump version (next release after this plan) and ship via CI/APK workflow;
  only claim green after exact-commit run.

## Out of scope for first proof

- Full toolchain packs (Java/Kotlin/Gradle, Rust, etc.) — add later as
  removable Alpine packs.
- Host/localhost bridge fallback or Codex app-server — only if prototype
  gate fails and Abdullah chooses a fallback.
- OpenCode desktop/web UI, plugins marketplace, OAuth login flows for
  external MCP servers.
- Auto-routing every ambiguous chat message to OpenCode; start explicit
  Plan/Code actions, add smart auto-classification only after reliability is
  proven.

## Risks and mitigations

1. **PRoot/seccomp interactions with OpenCode/Bun** — biggest unknown.
   Mitigated by WP2 diagnostic gate measuring real execution before UI work.
2. **Runtime executable under app data** — guest exec goes through PRoot;
   verify bound runtime dir is readable/executable by guest, runtime dir
   read-only; do not move executable into nativeLibraryDir (APK size).
3. **Model list drift / free list changes** — read ACP config options at
   runtime; treat static catalog as fallback and explain unavailable IDs.
4. **Foreground service/wakelock battery drain** — lazy start, idle sleep,
   active-duration expiry, release wakelock on idle, visible status; measure
   battery/RAM before claiming acceptable.
5. **Secrets inside same-uid sandbox** — env secrets are needed for
   ChatMain provider; document threat model, never put keys in config files/
   argv, and prefer OpenCode free models by default. Future: keep provider
   keys native-only or add process-level redaction.
6. **Process/session loss** — persist session IDs outside runtime; test
   kill/resume; show one-tap new session if resume fails.
7. **Android 14/15 foreground service limits** — keep active sessions
   bounded by Smart duration/idle sleep; test with screen off on the actual
   S21 Ultra.

## First implementation slice (what to build next)

Start with WP1 + WP2 diagnostic screen + WP3 codec/initialize, in small
commits on `main` (or a feature branch), each verified by CI. Then Abdullah
installs a diagnostic-enabled APK on his S21 Ultra and runs the WP2 gate;
its measurements decide WP4 onward. No OpenCode UI claims are made until the
gate passes.
