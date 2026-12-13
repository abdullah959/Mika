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
