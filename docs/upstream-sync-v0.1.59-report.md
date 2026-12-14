# Task A: upstream sync

Prepared 2026-12-13 for Muse review. No integration into fork main is performed.

- Fork base: `d9176460d` (full upgrade plan reread, including name correction).
- Selected upstream main: `ade9f07761f969884f08de07a9de94f66496f676`, newer
  than v0.1.59. The annotated v0.1.59 tag resolves to release commit
  `3788ae8571dc60f9d08a1e34b55ec94efdc38e50` (versionCode 60).
- Sync merge: `1e49e8e37771b17956afad61c7f8dcfe23f9fe81`.
- Branch: `chore/upstream-sync-v0.1.59`.
- Conflicts: **none**; Git's ort merge completed automatically. No upstream
  source file required a fork-specific edit or conflict resolution.
- Immediately after merge, `git diff <upstream-main> --name-only` returned
  only `docs/mika-upgrade-plan.md`; every other tracked file matched upstream.
  The plan is byte-for-byte unchanged from fork main. LICENSE, NOTICE and
  license files are also unchanged from fork base.

## UI and feature carryover

All source/features of the selected upstream commit carry over unchanged;
v0.1.59 is an ancestor of the synced HEAD. No v0.1.59 feature was omitted by
this fork. This is source/ancestry verification, not a phone UI test.

- Sidebar shortcuts remain in `chat/ui/ChatDrawer.kt:179`: saved tasks, plans,
  files, browser, mini apps, AI calls, teaching, and new project. `DrawerNav.kt`
  retains drag ordering and pin/unpin into More, including saved preferences.
- Chat search remains in `ChatSearch.kt`, with archive filters, matching text
  highlighting and query clearing. `DrawerBars.kt` and `ChatWithDrawer.kt`
  retain its wiring; no search or shortcut source file differs from upstream.
- Latest sidebar header, update button, search/new-conversation treatment,
  compact composer, task cards, settings grouping, image/video service setup,
  notification preferences and workflow text-step continuation all carry over.
- Upstream itself removed the background-screens page/child-chat list and the
  built-in OpenDesign Go preset in the selected history. Those upstream
  removals are carried over, not fork omissions. Existing configured providers
  remain supported according to upstream. This task does not restore an older UI.

The sync necessarily imports upstream's existing Chinese resources, prompts
and comments. It does not claim the plan's language sweep is complete. Task C
will change touched branding/build text to English; the larger Chinese-content
cleanup remains a separately reviewable task. No locale or feature was silently
deleted to make the sync appear smaller.

## Verification and handoff

Verified merge ancestry, exact upstream tree parity except fork docs, preservation
of upgrade plan/licenses, and clean working tree before this report. Builds/tests
must run through Abdullah's GitHub Actions; CI evidence is reported in the chat
and can be checked on this branch. Muse reviews before Abdullah tests.

Task B and Task C each branch from this synced base independently. Task C does
not implicitly include Task B; an eventual integrated build requires reviewed
integration by the owner/reviewer.
