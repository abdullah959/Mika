# Phase 0: sandbox inspection and pipeline proof

Prepared by Sol for Muse review, 2026-12-12 UTC. Scope: inspection,
an unmodified-main GitHub Actions build, and this report only. No app, UI,
build, runtime, provider, or permission code changed. Phase 1/2 has not started.

## Repository and plan

- Fork: https://github.com/abdullah959/Mika (upstream: wangzan101/Mika).
- Cloned main HEAD: `f7e1c8c34d7da44da266f8a552be0761ec4ffc4d`.
- Commit subject: `docs: add Mika upgrade execution plan`.
- Read all 224 lines of `docs/mika-upgrade-plan.md`, first from GitHub before
  other repository work and then from the completed clone. No repository
  `AGENTS.md` was present. The plan's `mika-fork-plan.md` and
  `opcoder-analysis.md` references are absent at this HEAD; this report uses
  the execution plan and Abdullah's explicit Phase 0 instructions.
- Report branch: `phase0/sandbox-report`, based on the HEAD above.
- `LICENSE`, `NOTICE`, and `licenses/` are preserved. No upstream sync/merge
  was attempted as part of this report-only task.

All source references below refer to this pinned HEAD, not a moving main.
App sandbox paths are under `app/src/main/java/com/wangzan101/mika/`;
core paths are under `core/src/main/kotlin/com/wangzan101/mika/core/`.

## Dev build: verified successful

Read `.github/workflows/test-apk.yml` completely and checked
`app/build.gradle.kts:19,73`. The workflow is named **Mika Dev APK**, accepts
`workflow_dispatch`, and runs:

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug -PdevInstall --stacktrace
```

With `devInstall` present, debug gets `applicationIdSuffix = ".dev"` and
`app_name = "Mika Dev"`; the base application ID is `com.wangzan101.mika`.
The resulting package is therefore `com.wangzan101.mika.dev`. Manifest
provider authorities use `${applicationId}`. This supports a separate Android
app identity, storage, and permissions; actual side-by-side installation,
launch, and chat remain untested on Abdullah's S21 Ultra.

The workflow copies `app-debug.apk` to `Mika-Dev-<short-SHA>.apk`, generates
`SHA256SUMS.txt`, and uploads both with `actions/upload-artifact@v7` under
`Mika-Dev-<full-SHA>`, retained for 14 days. Test reports upload on failure.

Evidence from the real main run:

- Run: https://github.com/abdullah959/Mika/actions/runs/49007134656
- Trigger: authenticated GitHub REST workflow dispatch on `main` (HTTP 204).
  `gh` is not installed, but existing GitHub authentication worked; no manual
  dispatch is needed.
- Built HEAD: `f7e1c8c34d7da44da266f8a552be0761ec4ffc4d`.
- Result: **completed / success**. Unit-test/build, prepare-download, and
  upload-APK steps all succeeded; failure-report upload was skipped.
- Build log: `BUILD SUCCESSFUL in 8m 10s` at
  `2026-12-12T18:08:21.6428488Z`; `58 actionable tasks: 57 executed, 1 from cache`.
  Both `:app:assembleDebug` and `:app:testDebugUnitTest` appear in the log.
  No exact test-case count is claimed from this task-level evidence.
- Artifact ID: `16630842807`.
- Artifact: `Mika-Dev-f7e1c8c34d7da44da266f8a552be0761ec4ffc4d`.
- Download page: https://github.com/abdullah959/Mika/actions/runs/49007134656/artifacts/16630842807
- Artifact ZIP size: **176,872,681 bytes**.
- APK entry: `Mika-Dev-f7e1c8c.apk`, **176,872,320 bytes** (168.68 MiB).
  Exact APK size was read from the artifact ZIP central directory using HTTP
  range requests, without downloading the full APK.
- CI-generated `SHA256SUMS.txt` records APK SHA-256:
  `730cbcb8ef79c098dc62efc391e5a533044f728f63629441bf93a47cb29652e9`.
  This is the workflow's checksum, not an independently recomputed local APK hash.
- GitHub artifact ZIP digest:
  `587c4e7d675a6511a602573324b4ee32bcad21b5754bba84561c90c2c278de24`.
  The ZIP digest and APK checksum apply to different files.

Builds and tests ran on GitHub Actions; no Android toolchain was installed or
run locally. Muse reviews this report and build evidence before Abdullah tests.
The broader plan's Phase 0 install acceptance is still pending that review
and Abdullah's phone checks; this report does not claim it has passed.

## 1. PRoot launch and every explicit bind

`cap/sandbox/AndroidSandbox.kt:202,236,283` calls `ProcRunner.argv()`.
`cap/sandbox/ProcRunner.kt:45` constructs this argv shape:

```text
<nativeLibraryDir>/libmikarun.so
  [--timeout <seconds>] --net on|off --max-file-mb <limit>
  [--pty --pty-cols <cols> --pty-rows <rows> --pty-size <host-file>]
  -- <nativeLibraryDir>/libproot.so
  --kill-on-exit --link2symlink -0 -r <filesDir>/sandbox/rootfs
  <bind arguments below> -w /workspace[/relative-cwd] <command argv...>
```

`-0` supplies emulated root identity, not Android root privilege. The native
launcher sets resource limits, optional network-off seccomp filtering, signal
handling and process-tree cleanup. `PROOT_LOADER` points to the packaged
`libproot_loader.so`; `PROOT_TMP_DIR` is `<cacheDir>/proot-tmp`.
The environment is cleared before an allowlist and validated explicit extra
variables are supplied (`ProcRunner.kt:77`; `AndroidSandbox.kt:593`).

Every explicit `-b` emitted by production `ProcRunner.argv()`:

| Host source | Guest destination | Condition |
| --- | --- | --- |
| `/dev/null` | `/dev/null` | Host path exists |
| `/dev/zero` | `/dev/zero` | Host path exists |
| `/dev/random` | `/dev/random` | Host path exists |
| `/dev/urandom` | `/dev/urandom` | Host path exists |
| `/dev/tty` | `/dev/tty` | Host path exists |
| `/dev/ptmx` | `/dev/ptmx` | Host path exists |
| `/dev/pts` | `/dev/pts` | Host path exists |
| `/proc` | `/proc` | Always |
| `/sys` | `/sys` | Always |
| `<filesDir>/sandbox/proc/stat` | `/proc/stat` | Stand-in exists |
| `<filesDir>/sandbox/proc/loadavg` | `/proc/loadavg` | Stand-in exists |
| `<filesDir>/sandbox/proc/uptime` | `/proc/uptime` | Stand-in exists |
| `<filesDir>/sandbox/proc/version` | `/proc/version` | Stand-in exists |
| `<filesDir>/sandbox/proc/vmstat` | `/proc/vmstat` | Stand-in exists |
| `<filesDir>/sandbox/home` | `/root` | Real directory exists, no symlink following |
| Selected private workspace directory | `/workspace` | Always |
| `<filesDir>/sandbox/skills` | `/opt/mika/skills` | Always |
| `<filesDir>/sandbox/mcp-cache` | `/opt/mika/mcp-cache` | Always |

Sources: `ProcRunner.kt:59`; `ProotDevices.kt:13,32`;
`RootfsInstaller.kt:314,376`; core `workspace/SandboxPaths.kt:8`.
The stand-in loop binds **every filename actually present** in `sandbox/proc`;
the installer currently creates the five listed candidates only when their
host `/proc` counterparts cannot be read. Actual device-dependent presence
was not measured. `/dev/fd`, `/dev/stdin`, `/dev/stdout`, `/dev/stderr` are
rootfs symlinks to `/proc/self/fd`, not additional binds.

The rootfs is selected with `-r`, not an extra `-b`. `/tmp` belongs to the
rootfs; the host proot temp directory is not a guest bind. There is no
whole-`/sdcard` bind or whole-`/dev` bind in this launch path.

**Boundary finding:** current shared HOME, skills, MCP cache, `/proc`, and
`/sys` exposure is broader than the upgrade plan's rootfs + chosen workspace +
config-home target. Skills are read-only through Mika's host file API, but
the PRoot bind has no read-only enforcement. Working-directory validation
does not make rootfs/HOME/cache read-only. PRoot pathname translation and
these binds must not be described as a kernel-enforced hard security jail.
A restricted ACP launch profile needs separate review in the later phase.

## 2. Rootfs, HOME, workspace and state on disk

`cap/sandbox/SandboxDirs.kt:26,31,95` defines private app directories. For
Android user 0 in Mika Dev, `<filesDir>` normally resolves to
`/data/user/0/com.wangzan101.mika.dev/files` (Android may expose `/data/data`
as an alias; other users have a different user ID).

| Purpose | Host location relative to app storage | Guest location |
| --- | --- | --- |
| Alpine rootfs | `files/sandbox/rootfs` | `/` |
| Persistent HOME | `files/sandbox/home` | `/root`, also `$HOME` |
| Project workspace | `files/sandbox/work/p-<project-ID>` | `/workspace` |
| Conversation workspace, safe ID | `files/sandbox/work/c-<conversation-ID>` | `/workspace` |
| Conversation workspace, other ID | `files/sandbox/work/h-<first-32-SHA256-hex-of-ID>` | `/workspace` |
| PRoot temporary files | `cache/proot-tmp` | No bind; launcher environment |
| Guest temporary files | `files/sandbox/rootfs/tmp` | `/tmp`, also `$TMPDIR` |
| Install/version state | `files/sandbox/state.json` | Not intentionally bound |
| Sandbox settings | `files/sandbox-settings.json` | Not intentionally bound |

HOME is migrated out of the original rootfs `/root` once. If migration fails
and external HOME does not exist, `/root` falls back to `rootfs/root`
(`SandboxDirs.kt:80`; `ProcRunner.kt:64`). Rootfs replacement preserves
workspace and external HOME; full sandbox reset deletes them.
`SandboxState.kt:118` requires a completed `Done` record and a `/bin/sh`
entry before declaring Ready. Its checkpoint is installer state, not child
process/session recovery. Bundled Alpine version is `3.22.7-7b1a5d5e3361`,
60,659,132 compressed bytes / 245,156,147 regular-file bytes
(`BundledRuntime.kt:6`).

## 3. Long-running child lifetime

- `AndroidSandbox.kt:95` uses a dedicated permanent launcher thread, avoiding
  accidental child termination when a coroutine pool thread is retired:
  the native launcher's parent-death signal follows its creating thread.
- `openProcess()` holds a revocable `SandboxTree` lease while its handle is
  owned; reset/rootfs replacement/workspace cleanup revokes the lease and
  terminates the process. Its native timeout is currently **3600 seconds**.
  `run()` also caps commands at one hour; `openShell()` uses timeout **0**.
- `terminal/TerminalHub.kt:30,123` owns terminal sessions at app scope;
  `TerminalSession.kt:96` drains output, watches exit/revocation, and owns
  input/cleanup. Leaving the terminal UI does not itself close the session.
  These classes do not acquire their own foreground-service or CPU wake lease.
- `SandboxForeground.kt:39` starts a **dataSync** foreground service only
  during `RuntimePreparer.current`; after preparation it stops itself and
  returns `START_NOT_STICKY`. It is not an ACP/terminal keepalive service.
- Existing agent tasks have a reusable background pattern: specialUse
  `TaskService`, shared CPU `PARTIAL_WAKE_LOCK`, and state-driven `KeepAwake`
  leases (`task/TaskService.kt:108`; `TaskLaunchOps.kt:241`;
  `KeepAwake.kt:29,173`). Waiting states release after a 30-second grace;
  the CPU lock has a six-hour safety cap. These protections do not attach
  automatically merely by calling `openProcess()`.
- Native `app/src/main/cpp/mikarun/mikarun.c:872,946,1015` sets parent-death
  signals, a child subreaper, resource/OOM priorities, and kills remaining
  descendants on completion, cancellation or timeout. Patched PRoot uses
  `PTRACE_O_EXITKILL` (`tools/sandbox/README.md:54`). Children are intentionally
  tied to Mika's lifetime; backgrounding a shell command does not detach it
  into a durable daemon. Memory pressure or Android app death can still kill it.

An ACP owner must later connect process lifetime to foreground/wake handling,
choose an explicit session timeout policy, and implement checkpoint/resume.
Screen-off ten minutes, kill/resume, and RAM measurements have not been run.

## 4. Stdin/stdout feasibility and ownership for ACP

**Yes at the transport level:** `AndroidSandbox.openProcess()` already accepts
arbitrary argv and returns `SandboxProcess` with writable `stdin`, readable
`stdout`, separate `stderr`, `awaitExit()` and `close()`.
Its `SandboxProcessHandle` owns the Java Process and tree lease
(`AndroidSandbox.kt:236,624`; core `cap/sandbox/SandboxPort.kt:108`).
`MikaApp.kt:205` already adapts this exact path to an MCP stdio launcher.
The existing `StdioMcpEndpoint` demonstrates newline-delimited JSON-RPC,
serialized writes, concurrent reads and separate stderr draining. Its MCP
handshake and method handling are not an ACP client; they must not be reused
unchanged. In particular, its reader ignores server requests containing
`method`, whereas ACP needs client-side request/permission handling.

Recommended later ownership: an app/session-scoped ACP session manager owns
the `SandboxProcess` handle and ACP read/write/lifecycle jobs, using
`AndroidSandbox` for launch. This proposed class does not yet exist.
`ProcRunner` only constructs argv/environment; `TerminalSession` owns a PTY
shell with merged output and echo behavior, so it is not the ACP transport.
Keep protocol stdout clean and drain stderr separately without exposing secrets.
No OpenCode executable or ACP handshake was run in Phase 0.

## 5. Smallest change to run another Alpine binary

For a later disposable proof, the launcher already needs **no new launch or
mount code**: safely place a compatible ARM64 musl executable, after verifying
its pinned archive checksum and safe extraction, in the existing rootfs
`usr/local/bin` with executable mode (0755), then launch its guest absolute
path through `SandboxPort.run()` for `--version` or `openProcess()` for stdio.
The existing PATH includes `/usr/local/bin`. An Alpine-packaged dependency
could instead use the existing `apk` path, subject to approved network/install
policy. No binary was installed or executed in this task.

Direct installation into `rootfs/usr/local/bin` is only the smallest proof;
rootfs replacement discards such manually copied files. A durable optional
runtime needs a pinned, hash-verified version directory outside the replaceable
rootfs, rollback/removal, and separate persistent OpenCode data/config with a
reviewed visibility/mount arrangement. Do not turn this proof into an APK
bundle or a second Linux system. Android-side launcher/loader executables
must remain in `nativeLibraryDir`; executing a downloaded binary directly
with Android ProcessBuilder is not the same as running it through PRoot.
Actual musl dependencies, Android execution constraints, Bun compatibility
and patched PRoot/seccomp behavior still require the plan's phone prototype.

## Official OpenCode ARM64 musl release

Checked the official documentation and GitHub latest-release endpoint on
2026-12-12 UTC, without downloading the archive into the repository:

- Documentation: https://opencode.ai/docs/ (Linux musl ARM64 download listed).
- Metadata: https://api.github.com/repos/anomalyco/opencode/releases/latest
- Latest stable release returned: **v2.5.1**, published
  `2026-12-09T20:39:51Z` (not a draft or prerelease).
- Asset: **opencode-linux-arm64-musl.tar.gz**, ID `857160336`.
- Exact compressed size: **130,989,675 bytes** (130.99 MB / 124.92 MiB).
- Pinned archive URL:
  https://github.com/anomalyco/opencode/releases/download/v2.5.1/opencode-linux-arm64-musl.tar.gz
- Official checksum source: the **SHA256SUMS** asset of that same release,
  https://github.com/anomalyco/opencode/releases/download/v2.5.1/SHA256SUMS
- Its exact matching line is:

```text
befa94dd732dbb13cfc10c01bb5c84cba25885ee82b4fa8edf656d6958ff96d7  opencode-linux-arm64-musl.tar.gz
```

The release asset API's `digest` independently reports the same value prefixed
with `sha256:`. This confirms official publication and the expected checksum;
it does not verify downloaded archive bytes or prove musl linkage with
`file`/`ldd`. Pin a version and compare downloaded bytes before later extraction.

## Review handoff and deferred owner request

This delivery changes only `docs/phase0-sandbox-report.md`. Evidence supports
the successful pipeline and existing stdio transport, with the limitations
above. No phase advancement, merge, installation, provider configuration or
phone interaction is authorized by this report. Muse reviews first; Abdullah
then performs side-by-side install/open/chat and separate-settings checks.

Abdullah additionally requested removing Chinese from the in-app experience.
He explicitly deferred it beyond Phase 0 while this task continues. Carry it
as a separate language/localization task for Muse to scope and review; no
language resources or UI strings are changed here.
