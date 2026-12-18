# Mika upgrade — Sol execution plan

Prepared 2026-12-12 for Abdullah. Roles agreed with Abdullah:
- **Muse (planner/reviewer):** owns the plan, breaks work into tasks, reviews
  every diff and test result, verifies the final result before Abdullah tests.
- **GPT-6.1 Sol via OPcoder/OpenCode (main coder):** does the coding work
  completely, task by task, and verifies its own work with evidence.
- **Abdullah (owner/tester):** approves fork/push/build steps, installs Mika
  Dev beside the original Mika, tests on his S21 Ultra, reports problems.
- **GitHub (`abdullah959/Mika` fork):** source of truth. Code lives there,
  not in chat or tunnel messages. Tunnel/chat is only for live instructions.
- OPcoder upgrading is deferred; Mika is the priority.

Source plan with all locked decisions: `mika-fork-plan.md` in this folder.
OPcoder feature analysis: `opcoder-analysis.md`.

## Rules for Sol (non-negotiable)

1. One task = one branch = one small, reviewable change. No giant commits.
2. Never claim done without evidence: build/test output, diff summary, and
   what was actually verified. Narration is not completion.
3. Keep Mika's mobile-native UI. Do not bundle OPcoder's Ubuntu runtime or
   WebView chat UI. Base APK stays light; heavy runtime is an optional
   downloadable module.
4. No client impersonation or proxy tricks for Zen free models or Xingchi.
   OpenCode is the genuine supported client; Sol/free models run inside it.
5. Secrets never in chat, code, logs, commits, or config diffs. API keys only
   via secure cards into Keystore-backed storage; model sees masked status.
6. Dangerous actions (send/delete/install/pay/unlock/shell outside workspace)
   always need Abdullah's approval. Sub-agents inherit, never exceed, his
   permission profile and cannot approve their own dangerous actions.
7. Preserve LICENSE/NOTICE and third-party notices (Apache-2.0 + GPL/LGPL
   components). Keep the fork synced with upstream wangzan101/Mika.
8. If blocked (Termux/OmniRoute died, build failed, unclear requirement),
   stop and report the exact blocker instead of guessing or looping.

## Phase 0 — Pipeline proof (first job, do this completely first)

Goal: prove fork -> build -> install works before changing any code.
1. Fork wangzan101/Mika to abdullah959 (needs Abdullah's approval).
2. In the fork, run Actions -> "Mika Dev APK" -> Run workflow on the
   unmodified code. It runs unit tests, builds with `-PdevInstall`, producing
   "Mika Dev" (`com.wangzan101.mika.dev`), artifact kept 14 days.
3. Abdullah downloads the artifact and installs Mika Dev beside original
   Mika 0.1.58; original app and data untouched.
4. Verify: Mika Dev opens, chat works with a configured model, settings and
   permissions are separate from the original.
Acceptance: side-by-side install works; build log + APK size reported.
Muse reviews the build result before Phase 1 starts.

## Phase 1 — P0 reliability: loop bug + permissions + timer/buttons

1. Loop fix: narration/intent text without a tool call is NOT a final answer
   in task/code mode. Auto-continue internally (call a tool, ask a real
   question, or finish with evidence). Explicit finish only on todo
   completion / finish tool with summary + evidence. Cap nudges, then
   escalate/fail over model or report honestly. Stall watchdog for
   no-progress. Checkpoint + resume after step limit/process death.
   Acceptance: a multi-step task completes without Abdullah sending ".".
2. Permission profiles tied to mode (read-only / coding / phone-control);
   approval gates for send/delete/install/pay/unlock/outside-workspace
   shell; audit log + kill switch; secret redaction; prompt-injection guard
   for screen/web/message content.
3. Live elapsed timer (mm:ss) + step x/max + current tool while working.
4. Short/Medium/Long answer buttons in chat bar, persisted per chat and
   globally, actually enforced (structure + output budget + self-check).
   Long = organized detail with cards, not a wall of text. Bangla/Banglish +
   simple English, summary first.

## Phase 2 — Plan/Code modes on real OpenCode in Alpine

Detailed implementation plan: [`docs/design/plans/2026-12-18-opencode-smart-mode.md`](design/plans/2026-12-18-opencode-smart-mode.md).

1. Prototype proof first: OpenCode Linux ARM64 musl build inside Mika's
   existing Alpine 3.22.7 proot sandbox (~61 MB compressed / ~245 MB
   unpacked rootfs). Test musl deps, Bun/OpenCode under patched
   proot/seccomp, background lifetime, ACP stdio (`opencode acp`, JSON-RPC).
   Fallbacks if blocked: authenticated localhost bridge to OPcoder/Termux
   runtime (prototype only), or Codex app-server as backup runtime.
2. Mika becomes the ACP client/mobile UI: session resume, model/mode
   selection, permission prompts, tool-call streaming, plan/todo cards,
   diffs, command output — rendered as native Mika cards.
3. Mode split: Chat = Mika native model + phone tools. Plan = OpenCode
   read-only planning agent. Code = OpenCode full coding (patch + diff
   review + test/build feedback loop + approval gates). Optional unified
   OpenCode mode later, after MCP phone-tool bridge + permission profiles.
4. Model routing inside OpenCode: routine Plan/Code -> Zen free models;
   hard architecture/bugs/final review -> Xingchi GPT-6.1 Sol (~300
   credit/day; measure burn per task before making Sol sole default).
5. Optional downloadable Code Runtime + on-demand Alpine toolchain packs
   (Core: OpenCode/bash/git/ripgrep/fd/jq/curl/ssh; Web: Node/npm/pnpm/TS;
   Python: pip/uv/venv; Java/Kotlin: OpenJDK/Gradle; Rust/C++: cargo/
   gcc/clang/cmake; Browser/Test only if reliable). Pinned, hash-verified,
   removable, bounded caches with clean button. Android APK builds stay on
   GitHub Actions (SDK tools are glibc).
Acceptance: one Plan session (read-only) and one Code session (patch + diff
   card + permission prompt) complete end-to-end via ACP with timer visible,
   without OPcoder/Termux running; base APK stays light.

## Phase 3 — OpenChamber feel, native Mika UI

Rich structured cards (tool/file/diff syntax-highlighted collapsible/plan
checklist/permission/progress with tok/s/code copy-run/tables/diagrams),
collapsible reasoning/tool groups, haptic vocabulary (tap/confirm/error/
done), spring animations for cards/sheets/mode switch, custom theme editor
(accent/background/bubble/code colors, presets, import/export).

Glass UI direction approved by Abdullah on 2026-12-12 from interactive
templates: frosted-glass pull-down panel from the top (model/settings
tiles + toggles) over a gradient background; background blur is
proportional to how far the panel is pulled (little pull = little blur,
full pull = full blur, never all-at-once), with a subtle background
zoom-out (~4.5% scale-down, slight downward shift) as the panel opens,
both reversing smoothly as it closes; buttery smoothed/spring motion with
haptic snap. Bottom glossy frosted-glass segmented bar (Chat/Plan/Code/
Team) with a glass capsule indicator that glides smoothly between options
on slide or tap, background colors visible through the glass.

## Phase 4 — Self-power + secure config

Mika inspects itself: app/runtime versions, Alpine packages, toolchain
packs, OpenCode/provider/model status, storage/RAM/battery, jobs/ports,
workspace, skills/MCP, redacted logs. Typed config changes (providers,
base URL, model, headers, mode defaults, MCP/skills, packs, themes) shown
as diff cards with backup -> validate -> test -> rollback. Secure secret
cards into Keystore; model sees saved/masked only. Self-knowledge docs in
workspace; self-code ships via GitHub Actions, never silent APK rewrite.
Acceptance: a test secret never appears in chat/logs/diff/tool output.

## Phase 5 — Sub-agent Community

Team/Community tab: agent roster cards (name/avatar/role/model/status/
current task/timer/cost), create/edit/clone/disable, templates (planner/
researcher/coder/reviewer/tester/UI/writer/phone/custom), per-agent prompt/
skills/tools/permission/model/budget. Shared task board/blackboard, visible
agent-to-agent messages + group thread, structured handoffs (task -> result
+ evidence + questions), help/review requests, optional debate/vote.
Four work styles for Abdullah: direct assign to any sub-agent; delegate via
main Mika; approve an auto-proposed team; define/reuse his own workflow.
Execution: parallel where independent, sequential where dependent; each
coding agent is Mika-native or its own OpenCode ACP session; workspace
isolation per agent, merge via review/diff gate; budgets, concurrency
limits for RAM/battery, checkpoint/resume, audit log, kill switches.

## Verification loop for every task

1. Sol codes on a branch, runs tests/build, pushes, reports evidence.
2. Muse reviews diff + evidence against this plan; sends fixes via tunnel.
3. Sol fixes, re-verifies, GitHub Actions builds Mika Dev APK.
4. Abdullah installs beside original Mika and tests; reports in Banglish:
   problem / which screen / expected vs actual / how often.
5. Only then merge. Final result of each phase is checked by Muse before
   Abdullah is asked to test.

## Known environment risks

- OPcoder depends on Termux OmniRoute (port 20128); Termux keeps dying
  ("press Enter" session end), taking OPcoder/tunnel down (502). Mitigations
  for Abdullah: termux-wake-lock, Battery Unrestricted, Never sleeping
  apps, Recents lock, Termux:Boot auto-start (sshd + pm2 resurrect),
  watchdog restart. Disk is not the cause (~10 GB free on 2026-12-12).
- Tunnel URLs are temporary and change on restart; no web console password
  was set as of 2026-12-12, so a tunnel link alone grants access — set one
  and never share links.
- Mika fork did not exist yet and the fork approval was declined once on
  2026-12-12; do not retry without Abdullah explicitly asking.

## Runtime detail (exactly what Sol will do)

1. Inspect Mika's existing sandbox code first (`cap/sandbox/AndroidSandbox.kt`,
   `ProcRunner.kt`, `RootfsInstaller.kt`, `SandboxDirs.kt`, `SandboxState.kt`,
   `SandboxForeground.kt`, `terminal/TerminalSession.kt`) and reuse its proot
   launch, rootfs install, dirs, and foreground-service patterns. Do not build
   a second Linux system.
2. Runtime manager: download a pinned OpenCode Linux ARM64 musl build into
   Mika's private storage as an optional Code Runtime, verify SHA-256 before
   extracting, show version/size, support update and full removal. Base APK
   does not bundle it.
3. Prototype gate before UI work: run `opencode --version` and `opencode acp`
   inside Mika's Alpine/proot on Abdullah's S21 Ultra; prove musl deps,
   Bun/OpenCode under patched proot/seccomp, stdio JSON-RPC handshake, and
   background lifetime. Report evidence; if blocked, stop and use the
   fallback decision instead of hacking around it.
4. Process launcher: Mika starts `opencode acp` as a child process inside the
   sandbox with controlled HOME, workspace, config dir, and environment;
   foreground service + wake handling while a session runs; watchdog restart
   with checkpoint/resume; redacted logs; clean stop/kill switch.
5. ACP client in Kotlin: initialize, session new/load/resume, prompt, cancel,
   model/mode selection, permission requests, tool-call updates, plan/todo
   updates, streaming text. Every event maps to a native Mika card with live
   elapsed timer.
6. Provider config: OpenCode config generated by Mika; Zen free models and
   Xingchi GPT-6.1 Sol configured inside OpenCode so it is the genuine client.
   API keys come from secure cards/Keystore and are injected at launch, never
   written to chat, logs, or plain config files.
7. Workspace binding: user picks a project folder; OpenCode works only inside
   it in Code mode; Plan mode is read-only; destructive/outside-workspace
   actions go through Mika permission cards.
8. Toolchain packs on demand via Alpine packages (Core/Web/Python/Java-Kotlin/
   Rust-C++), pinned and removable with bounded caches and a clean button.
9. Acceptance: Plan session read-only and Code session patch+diff+permission
   complete end-to-end via ACP on the phone, timer visible, without
   OPcoder/Termux running; runtime removable; base APK stays light.

### Runtime hardening (review additions, 2026-12-12)

1. Prototype go/no-go criteria, measured not guessed: ACP handshake < 5s;
   screen off 10 minutes and process still alive; kill -9 mid-task and the
   same session resumes; RAM use recorded. `file`/`ldd` must prove the binary
   is a real musl build, not glibc running through gcompat.
2. Binary fallback chain, decided in advance: official musl build first
   (official releases publish `opencode-linux-arm64-musl.tar.gz`, ~124 MB at
   v2.5.0); if unavailable, Bun musl compile; then npm install; then stop and
   report. Hash verified against the official release checksum, version
   pinned, previous version kept for rollback.
3. Hard workspace jail: proot binds limited to rootfs + chosen workspace +
   config home only. Never bind all of /sdcard; only the folder Abdullah
   picks. Permission cards are policy, the bind list is the real wall.
4. Session durability: OpenCode data directory kept separate from the runtime
   version directory, so runtime updates never delete sessions/config.
   Kill/resume tested in the prototype, not assumed.
5. Failure UX: corrupt download deletes and retries; bad update rolls back to
   the previous version; any stall shows a clear native error card with the
   reason and next action, never a silent loop.
6. Toolchain packs stay out of the first proof: ACP core first, heavy packs
   (Java/Kotlin, Rust) only after the prototype passes.

## Language rule (Abdullah, 2026-12-12)

No Chinese language anywhere in Abdullah's Mika fork. The app UI, prompts,
cards, errors, and settings must be English/Bangla/Banglish only. Remove the
Chinese locale resources (`values-zh`, `values-b+zh+Hant`) and replace any
hardcoded Chinese user-facing strings, system prompts, and default content
with English (Bangla where Abdullah-facing). Code comments/docs in Chinese
are cleaned up as files are touched; a full sweep is its own task because
upstream Mika is Chinese-heavy (about 1,315 files / 32,712 lines under
app/src/main at inspection). Keep LICENSE/NOTICE and third-party notices
intact. Add a CI/check script that fails if Chinese characters appear in
user-facing resources or new code, so upstream syncs cannot quietly bring
them back.

## App name (Abdullah, 2026-12-12)

The fork's agent name is **Nusa Agent**; the display name shown in the app
and launcher is simply **Nusa**. Keep the dev package side-by-side during
development; rename display strings/branding to Nusai, no Chinese text.

## Priority order (Abdullah, 2026-12-12)

The single biggest problem is the loop stopping early: the model narrates
instead of calling tools, does not finish step by step, and answers early
as if the task were done. Fixing this loop reliability is P0, before new
features and before UI polish. Features and UI design are separate tracks:
engine/feature work ships first with functional UI; glass/rich-card design
is layered on after, except cards that a feature itself needs (todo, diff,
permission, timer) which are designed with that feature.

## Shortcut cards row (Abdullah, 2026-12-12, screenshot)

The drawer top shortcut cards (currently Browser, Teach Mika, AI calls)
become a horizontally swipeable row with more shortcut cards added.
Abdullah will send screenshots of what each added card must open; record
each card here as he sends them. Functional first, glass polish later.

## Mika Dev test feedback (Abdullah, 2026-12-13)

Install/chat works side-by-side. Mika Dev feels much slower than original
Mika. UI differences he noticed (more sidebar shortcuts, chat search) came
from upstream commits after his installed v0.1.58, not from our changes;
he likes the extra shortcuts and search. Top features should be in the
sliding card system. UI rearrangement fixes come in polish stage.
Performance is a real task: Mika Dev is a debug build (assembleDebug),
which is inherently slower than the optimized release original; add an
optimized dev build variant / baseline profile and profile startup,
scroll, and reply latency before judging final speed.

## Name correction (Abdullah, 2026-12-13)

Confirmed spelling is **Nusa Agent**, display name **Nusa** (supersedes
the earlier "Nusai" spelling everywhere).

## Smart mode (Abdullah idea, 2026-12-13)

One clear toggle: **Smart mode**. ON: OpenCode runtime starts and drives
the work (Plan/Code and general tasks) through ACP, Nusa UI renders it.
OFF: OpenCode stops/sleeps and Nusa's own native harness works alone,
fast and light. Both engines must be good: native harness gets the loop
fix and reliability work so it performs well and does not make mistakes
when Smart is off; Smart ON must not be the only usable path.
Caveat: OpenCode doing *everything* including phone control needs the
MCP bridge exposing Nusa phone tools to OpenCode with per-tool approval;
until that bridge exists, Smart ON covers coding/general/file/web work
and phone-control tasks route to the native harness. Toggle state is
visible in the chat bar, session survives toggling, and Smart ON shows
runtime status + elapsed timer.

### Smart mode lifecycle and auto-sleep (Abdullah, 2026-12-18)

Agreed additions from Abdullah's discussion (2026-12-18):

1. **Auto-sleep:** even while Smart mode is ON, if there is no Smart work
   for a short idle window (default 5–10 minutes, tunable), the OpenCode
   runtime and sandbox go to sleep on their own to save battery and RAM;
   the next Smart task wakes them automatically. Chat/native tasks must
   never start or keep the runtime awake.
2. **Active-duration option:** a visible setting for how long Smart mode
   stays active after it is turned on / after the last Smart task, e.g.
   **5 / 10 / 15 / 30 minutes / until I turn it off**, with a clear
   countdown or status in the chat bar. When the chosen time runs out,
   Smart mode auto-turns OFF cleanly (or asks if a task is still
   running) instead of staying silently on forever. Default stays short
   (10 minutes) so a forgotten toggle cannot drain the battery.
3. **Honest startup state:** first Smart start shows an "engine
   starting…" progress card with a spinner/timeout instead of looking
   frozen; a failed/timed-out start reports the reason with retry/stop
   actions.
4. **One brain, two engines:** Chat always stays on Nusa's native front
   desk. With Smart ON, Plan/Code work runs on OpenCode and phone
   actions go through the Nusa tool bridge (native harness fallback
   until the MCP bridge exists); with Smart OFF nothing OpenCode-related
   runs. Never let two loops work the same request at once.
5. **Model config for Smart mode:** default is an OpenCode free model
   (Big Pickle, `opencode/big-pickle`) requiring no API key or provider
   setup; the Smart mode model picker lists the current OpenCode Zen free
   chat models and also lets the user reuse the Nusa chat main model
   (global or per-chat override), open the chat model picker, or jump to
   Nusa's provider/key settings. The choice is stored in SharedPreferences
   (`smart_mode`) and resolved to the OpenCode model id (`opencode/<id>`)
   when the engine starts. Nusa provider/key settings remain the single
   place for own-provider credentials; secrets stay keystore-backed and
   are never logged. The free-model catalog must be checked against the
   pinned OpenCode runtime during the prototype (the list changes upstream).
6. **Clean OFF:** turning Smart off or reaching the time limit must
   actually stop/put to sleep the proot/OpenCode process, background
   service and wakelock (not only flip the UI toggle).
7. **Session durability:** OpenCode session data lives outside the
   runtime version directory so toggling Smart mode, runtime updates or
   app restarts preserve the session and allow resume.
8. **Measure before claiming speed:** prototype proof must record
   startup time, wake-from-sleep time, idle RAM and battery impact, plus
   how long phone-tool bridge calls take; accept/reject thresholds are
   set from those measurements, not guessed.
9. **Prepared base runtime (Abdullah, 2026-12-18):** the goal is
   OPcoder-like ready performance, so everything a normal Smart task
   needs must already be present before the user asks — OpenCode binary,
   shell/coreutils, git, ripgrep, fd, jq, curl, SSH, Node/npm where
   needed, and the Alpine package manager/network setup. Heavy stacks
   (Java/Kotlin, Rust/C++, Python extras) stay optional downloadable
   packs. The model self-installing a missing tool is only a fallback,
   never the normal path; a basic Smart coding session must work without
   waiting for tool downloads. Prototype must verify the prepared base
   tool set is present and works under proot/musl.

## Abdullah feedback 2026-12-13 (after latest Mika update)

- Biggest loop problem seems fixed upstream: work no longer stops.
- But tool calls start slower than before.
- When Abdullah names a specific/specialist tool, Mika does not use
  it; it does something else instead.
- Mika needs to verify itself first before acting/answering.
Nusa requirements from this: fast tool-call start (measure time to
first tool call), tool-choice obedience (a user-named tool is used, or
Mika explains why not before substituting), and verify-before-act /
verify-before-answer checks in the native harness. Sol should check
what upstream changed in the loop during sync so Nusa keeps the fix.

## Fix list from Abdullah screenshot/feedback 2026-12-13 17:35

Evidence: Mika first confidently claimed it used its new fetch tool
(not MCP), then in the next message said it has no record of the 15
political news sources and cannot say whether fetch or MCP was used.
Abdullah: fetch tool took very long to use; memory system feels weak.
He is telling Muse everything because Muse will do the next work.

Nusa fixes required:
1. Tool audit trail: every tool call logged (tool name, time, duration,
   result) and visible in a process card; the agent answers "which
   tool did you use" from the log, never from guessing. No confident
   claim then contradiction.
2. Memory strength: durable memory file + search before answering
   about past work; if no record, say so first, not after claiming.
   Session/tool history must be retrievable across chats.
3. Fetch speed: parallel fetch for many links, timeout + retry with
   clear progress, cache; measure and show per-link status instead of
   one long silent wait.
4. Consistency check before answering: verify claim against tool log
   and memory (verify-before-answer already in Task B criteria).

## MCP connection reliability (Abdullah, 2026-12-13 17:43)

Original Mika: connecting some MCP servers sometimes fails. Unknown
yet how Nusa build behaves (untested). If it is a real problem, fix it:
- Diagnose first: reproduce with Abdullah's MCP server configs (names/
  transports only, no secrets in chat), check stdio vs HTTP/SSE,
  auth headers, timeout, Alpine/proot process spawn, Node/npx cache.
- MCP manager UX: test-connection button, clear error reason card
  (not silent failure), retry with backoff, per-server status + logs,
  tool list shown after connect, reconnect on app restart.
- Acceptance: Abdullah's previously failing MCP servers connect, or
  the exact external reason is proven with evidence.

## Sol progress report 2026-12-13 17:47 (via Abdullah)

Task A done/pushed: chore/upstream-sync-v0.1.59 commit db9088b,
upstream ade9f0776, no conflicts, plan/LICENSE/NOTICE intact, sidebar
shortcuts/reorder/pin/chat search present, 4 CI jobs pass (run
49112425546). Task B phase1/loop-reliability commit 3a83be1:
regression first (6 new tests failed among 5373 core tests), then fix:
narration auto-continues in task mode, finish_task needs nonblank
summary + successful tool-call evidence ID from this run (fabricated
IDs rejected), max 3 nudges then explicit incomplete failure, 180s
model timeout; 10 new tests, core/CLI/relay pass, Android check +
independent review pending. Task C not started; no branch merged.
Muse review still required before Abdullah tests.

## Token burn (Abdullah screenshots 2026-12-13 18:57)

"How it went" shows 22s / 4 steps / 214K tokens for a past-task search,
and per-step model time ~20s while action time is milliseconds. Mika
narrates at every step (hidden unless process opened) and apparently
resends large context/tool results each step. Abdullah suspects heavy
token burn — screenshots support it.
Nusa fixes: minimal/no per-step narration in task mode (status card
instead), batch parallel tool calls in one step, compact context
(summarise tool results, don't resend full pages), cache, cheaper
model for routine steps, visible token/cost counter per task with
budget cap, and report model-time vs action-time in process card.
Acceptance: same 15-source fetch task measured before/after tokens.
Owner: Muse (Abdullah assigned 2026-12-13: "Ai fix ta tumi korbe").

## Update 2026-12-13 evening
- Review done: Task A PASS; Task B PASS-with-fixes (answer-only
  no-evidence finish, Abdullah decided OpenChamber-style modes:
  Build/Code = chat + action when needed; Plan = answer/plan only,
  cannot act; tool call only when needed). Task C not started.
- Button plan 1: remove top-right voice button, move new chat to
  top-right (left menu only, right new chat + three-dot).
- Button plan 2: Temporary chat in three-dot menu; visual
  difference = C, banner under top bar. App close / leaving session
  deletes it; no history/memory.
- Templates: full-screen, original UI from source, not chat cards.
  Approved template: nusa-chat-template.
- Plan/Code mode implementation still needed (not in Mika):
  mode toggle + permission rules native first, OpenCode engine
  Phase 2.
