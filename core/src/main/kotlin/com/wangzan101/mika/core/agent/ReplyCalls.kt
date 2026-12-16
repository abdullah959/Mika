package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.prompt.Feedback
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PROGRESS_CALL = "task_progress"

internal fun List<Part>.firstActionCall(): Part.ToolCall? =
    filterIsInstance<Part.ToolCall>().firstOrNull { it.name != PROGRESS_CALL }

/**
 * Keeps the provider's call order and IDs. Progress mistakenly sent as a call goes through the
 * text-block validation. Several action calls are all executable only when every one is declared
 * parallel-safe and all call IDs are distinct; otherwise only the first action runs and the rest
 * are answered as skipped, so a state-changing or dependent call is never batched by accident.
 */
internal class ReplyCalls(
    parts: List<Part>,
    parallelSafe: (String) -> Boolean = { false },
    accept: (CompletionPlanBlock.Extracted) -> Boolean,
) {
    private val calls = parts.filterIsInstance<Part.ToolCall>()
    val actions = calls.filter { it.name != PROGRESS_CALL }
    val action = actions.firstOrNull()
    val isEmpty = calls.isEmpty()

    /** The action calls to run, in reply order: all of them for an all-parallel-safe set, else the first. */
    val executable: List<Part.ToolCall> =
        if (actions.size > 1 && calls.map { it.id }.distinct().size == calls.size && actions.all { parallelSafe(it.name) }) actions
        else listOfNotNull(action)

    private val reports = calls.filter { it.name == PROGRESS_CALL }.associate { call ->
        val ok = accept(CompletionPlanBlock.fromCall(call.argsJson))
        call.id to Part.ToolResult(call.id, buildJsonObject {
            put("ok", ok)
            if (!ok) put("error", "invalid_task_progress")
            put("message", Feedback["progress_call_format"])
        }.toString(), isError = !ok)
    }

    /** One tool message answering every call in the reply: executed results by call ID, progress reports, skipped rest. */
    fun results(executed: Map<String, Part.ToolResult>): Message {
        val results = calls.map { call ->
            executed[call.id] ?: reports[call.id] ?: Part.ToolResult(call.id, buildJsonObject {
                put("ok", false)
                put("error", "parallel_tool_call_skipped")
                put("message", Feedback["parallel_call_skipped"])
            }.toString(), isError = true)
        }
        return Message(Role.Tool, results, Author.Mika)
    }

    fun results(executed: Part.ToolResult? = null): Message =
        results(executed?.let { mapOf(it.callId to it) } ?: emptyMap())

    /** 回复被输出上限截断:参数可能只写了一半,一个调用也不执行,每个动作调用回一条截断错误让模型重来。 */
    fun truncated(): Message = Message(Role.Tool, calls.map { call ->
        reports[call.id] ?: Part.ToolResult(call.id, buildJsonObject {
            put("ok", false)
            put("error", TRUNCATED_CALL)
            put("message", Feedback["truncated_call"])
        }.toString(), isError = true)
    }, Author.Mika)

    companion object {
        const val TRUNCATED_CALL = "truncated_tool_call"
    }
}
