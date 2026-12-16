package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.run.record.RunEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Explicit task completion is a loop control, never a device or workspace action. */
internal class TaskCompletion(private val maxNudges: Int = MAX_NUDGES) {
    private val evidence = linkedSetOf<String>()
    private var nudges = 0
    private var actionsTaken = 0

    fun observed(call: Part.ToolCall, content: JsonObject) {
        if (content["ok"] == JsonPrimitive(true) && call.name !in NON_EVIDENCE) evidence += call.id
    }

    fun invalidateEvidence() { evidence.clear() }

    fun actionExecuted(name: String? = null) {
        nudges = 0
        // Waits/questions are not work actions; only real tool work
        // makes evidence mandatory for finishing.
        if (name == null || name !in NON_EVIDENCE) actionsTaken++
    }

    /** A finish the loop may accept after repair: the summary to deliver and the real evidence behind it. */
    data class Repaired(val summary: String, val evidence: List<String>)

    /**
     * Repair a finish_task call instead of wasting a model round on its shape: a missing or blank
     * summary falls back to the reply text beside the call, and missing/empty evidence is filled
     * with this run's successful evidence call IDs (the most recent [MAX_EVIDENCE]). Supplied
     * evidence that names real calls keeps those (invented IDs beside them are dropped); supplied
     * evidence naming no real call at all is invented-only and is rejected, never silently
     * replaced. With no evidence to fill and no work action taken, it is an answer-only finish.
     * Returns null when there is no usable summary, or work was done but no successful evidence
     * exists to stand behind the finish.
     */
    fun repaired(call: Part.ToolCall, replyText: String): Repaired? {
        val args = runCatching { Json.parseToJsonElement(call.argsJson) as? JsonObject }.getOrNull()
        val suppliedSummary = (args?.get("summary") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        val summary = listOfNotNull(suppliedSummary, replyText.trim())
            .firstOrNull { it.isNotEmpty() }?.take(MAX_SUMMARY) ?: return null
        val supplied = args?.get("evidence") as? JsonArray
        val refs = when {
            supplied == null || supplied.isEmpty() -> evidence.toList().takeLast(MAX_EVIDENCE)
            else -> {
                val real = supplied.mapNotNull { ref ->
                    (ref as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it in evidence }
                }.distinct()
                if (real.isEmpty()) return null
                real.takeLast(MAX_EVIDENCE)
            }
        }
        if (refs.isEmpty() && actionsTaken > 0) return null
        return Repaired(summary, refs)
    }

    fun summary(call: Part.ToolCall): String? = runCatching {
        val args = Json.parseToJsonElement(call.argsJson) as? JsonObject ?: return null
        if (args.keys != setOf("summary", "evidence") &&
            args.keys != setOf("summary", "evidence", "no_tool_needed")) return null
        val summary = (args["summary"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 16_000 } ?: return null
        val refs = args["evidence"] as? JsonArray ?: return null
        if (refs.size > 32) return null
        if (refs.isEmpty()) {
            // Answer-only finish: deliberate, reason required, and only
            // when no work action was taken in this run. Once any action
            // ran, evidence IDs are mandatory as before.
            if (actionsTaken > 0) return null
            val reason = (args["no_tool_needed"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= 500 } ?: return null
            return summary
        }
        if ("no_tool_needed" in args) return null
        if (refs.any { ref ->
            val id = (ref as? JsonPrimitive)?.takeIf { it.isString }?.content
            id == null || id !in evidence
        }) return null
        summary
    }.getOrNull()

    /**
     * A plain-text final answer the loop may accept as the finish, with no extra finish_task
     * round: work was done and successful evidence stands behind it. No evidence (nothing done,
     * or everything failed) returns null, so narration before any work still gets nudged.
     */
    fun plainAnswer(text: String): Repaired? {
        val summary = text.trim().takeIf { it.isNotEmpty() }?.take(MAX_SUMMARY) ?: return null
        if (evidence.isEmpty()) return null
        return Repaired(summary, evidence.toList().takeLast(MAX_EVIDENCE))
    }

    fun nudge(): String? {
        if (nudges >= maxNudges) return null
        nudges++
        // Cap the IDs spelled out in a nudge so a long run cannot inflate every reminder.
        val refs = evidence.toList().takeLast(MAX_NUDGE_EVIDENCE).joinToString(", ").ifEmpty { "none yet" }
        return "Task is still running ($nudges/$maxNudges continuation reminders). " +
            "Narration is not completion. Call the next tool now, use ask_user for a real question, " +
            "or call finish_task with a summary and successful evidence call IDs " +
            "(answer-only with no tool needed: evidence [] plus a no_tool_needed reason). " +
            "Available evidence IDs: $refs. If blocked, use end_not_done and explain the blocker."
    }

    companion object {
        const val NAME = "finish_task"
        const val MAX_NUDGES = 3
        const val MAX_NUDGE_EVIDENCE = 8
        const val MAX_EVIDENCE = 32
        const val MAX_SUMMARY = 16_000
        const val MODEL_TIMEOUT_MS = 300_000L
        const val INSTRUCTIONS = "Task mode: plain text before any work is progress, not a final answer. " +
            "Use tools only when the task needs them; a normal answer needs no tool call. " +
            "Once the work is done, a plain-text final answer finishes the task by itself; " +
            "or call finish_task with a summary and evidence referencing successful " +
            "tool-call IDs from this run. If no tool was needed and none was used, finish with " +
            "evidence [] and a no_tool_needed reason instead. " +
            "Call finish_task on its own, never together with other tool calls. " +
            "Do not treat a partial checklist as completion. Ask real questions with ask_user; " +
            "report blockers with end_not_done. Never invent evidence."
        val SPEC = ToolSpec(NAME,
            "Explicitly finish this task with its result summary and successful evidence call IDs. " +
                "Answer-only tasks that used no tool finish with evidence [] plus a no_tool_needed reason. " +
                "Use only after all requested work is complete; narration alone does not finish a task.",
            """{"type":"object","properties":{"summary":{"type":"string","minLength":1,"maxLength":16000},"evidence":{"type":"array","minItems":0,"maxItems":32,"items":{"type":"string"}},"no_tool_needed":{"type":"string","minLength":1,"maxLength":500}},"required":["summary","evidence"],"additionalProperties":false}""")
        // A successful wait only reports that time or an event elapsed; it is not work evidence.
        private val NON_EVIDENCE = setOf(
            "wait", "phone_wait", "phone_event", "web_wait_for",
            "ask_user", "request_confirmation", "hand_to_user", "end_not_done", NAME,
        )
    }
}

internal fun AgentLoop.stalled(reason: TaskStallReason, kind: FailKind = FailKind.Model): TaskState.Failed {
    emit(RunEvent.State(now(), "task_stalled", reason.name))
    return FailureTexts.failed(FailureCode.TaskStalled(reason), kind)
}
