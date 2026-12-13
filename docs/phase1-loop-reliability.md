# Task B: loop reliability design and evidence

## Intent and approach

Implement the owner's supplied P0 requirement inside the existing Kotlin loop.
Product task loops (`explicitTaskCompletion = true`) require an explicit completion
call; legacy evaluation loops retain their current answer-review contract.
The normal front-desk conversation remains unchanged. A session-local
`finish_task` control call carries a nonblank summary and evidence references
to successful tool-call IDs from this run. It performs no phone/file action.
Existing permission gates and `ask_user` continue unchanged.

Alternatives considered: intent-text matching is language-dependent and misses
novel narration; accepting any nonempty text reproduces the current bug.
An explicit control call makes completion deterministic without another model.

Three consecutive non-action replies receive internal continuation notices.
The fourth surfaces a clear Model failure and recorded stall event. This bounds
extra model cost while allowing recovery from a single missed tool call.
A 180-second model-request watchdog surfaces TimeLimit failure; it does not
wrap legitimate user/permission waits or tool execution. Existing action guards
and NewDataTracker retain responsibility for repeated ineffective tool actions.
No silent model/provider switch, permission overhaul or runtime work is added.

## Root cause at synced base db9088b27

- `core/.../agent/AgentLoop.kt:587`: no action call routes to `handleAnswer`.
- `AgentLoop.kt:613`: only empty/truncated replies receive the normal nudge.
- `AgentLoop.kt:637`: `beforeAccept` defaults to acceptance.
- `AgentLoop.kt:658`: plain nonempty narration reaches `conclude`.
- `core/.../agent/AgentLoopFinish.kt:100–103`: when reviewFinalAnswer is false,
  sources are collected and the text is returned as Succeeded without proving
  an action or completion. The final-turn path at :176 can also do this.
- `app/.../task/RunAgentStage.kt:126` and `RunToolStage.kt:130` select that
  product path. Parent and child task loops both inherit the new control policy.

## Implementation plan

- [ ] Add regression tests using the real AgentLoop and scripted model boundary:
  narration then action then explicit finish; explicit finish ends; four
  narration replies fail; stalled request fails with virtual time; unsupported
  evidence and step-limit closeout cannot claim success; legacy answer path works.
- [ ] Push tests first and run core CI on GitHub to observe expected failures.
- [ ] Add a focused TaskCompletion control/parser; offer it only in task mode,
  guard no-tool completion and model waits, and keep explicit finish subject to
  existing unread-result, language, steer and conclusion checks.
- [ ] Run core and app checks on GitHub, report exact result/failures, verify
  diff and source preservation, push reviewable branch. No merge.

## Review focus

Evidence IDs must originate in successful results of the current run; malformed
finish, truncated replies, task_progress-only replies, exhausted step budgets,
steering/cancellation and a real ask_user wait must not bypass the policy.
Narration counters reset only after an executed action. Text arrival alone does
not satisfy the watchdog: requests have a bounded total duration.

## Validation

Initial implementation at `3a83be1ce` passed all four CI jobs in run
https://github.com/abdullah959/Mika/actions/runs/49119793304.
Independent review then found stale evidence after steering and premature outer
batch evidence. Five additional regression tests at `301857230` reproduced
both steering paths and both incomplete-batch cases: run
https://github.com/abdullah959/Mika/actions/runs/49123234032 reported 5,381
core tests, four expected failures and one skipped. The successful-batch case
passed. This run demonstrates the bugs; it is not passing validation.

The correction resets completion state at each run, invalidates evidence in
the shared steering-consumption helper (including interrupted requests), and
admits the outer batch ID only from the final successful batch result. A
successful prefix still resets the continuation budget but supplies no outer
batch evidence. Existing permission gates are preserved.
Follow-up source review of `df528a01a` confirmed both P1 findings resolved and
found no new important issues. It checked shared steering consumption, final
handoff races, complete batch results, permission gates and sequential run
reuse. The reviewer ran no tests. Corrected-head CI run
https://github.com/abdullah959/Mika/actions/runs/49125042536 is pending.
That corrected run passed Android, CLI and relay; core reported 5,381 tests,
one failure and one skipped. The remaining failure was the permission fixture:
the existing English risk detector recognizes "Pay now", whereas "Submit order"
did not activate a payment gate. The fixture now uses the recognized payment
label, preserving the existing permission policy. A further CI run is required.
No device reliability claim is made before Muse review and Abdullah's testing.
