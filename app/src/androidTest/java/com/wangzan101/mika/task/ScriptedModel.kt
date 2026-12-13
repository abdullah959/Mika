package com.wangzan101.mika.task

import com.wangzan101.mika.DeviceTaskState
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.ToolSpec
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A scripted model for device tests. Each main request reports its history and waits for a scripted reply. */
class ScriptedModel : ChatModel {
    class Call(val number: Int, val messages: List<Message>)

    // Keep enough context for workflow tests; this fixture does not test history compaction.
    override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
    private val calls = Channel<Call>(Channel.UNLIMITED)
    private val replies = Channel<List<Part>>(Channel.UNLIMITED)
    private val n = AtomicInteger()
    private val successfulToolCallIds = ConcurrentHashMap.newKeySet<String>()
    /** Number of final-answer review requests received. */
    val verifierRequests = AtomicInteger()
    /** Number of stop-summary requests received; these are answered outside the script. */
    val summaryRequests = AtomicInteger()
    @Volatile var stopSummary: String = ""
    /** Fixed review result; defaults to pass. */
    @Volatile var verdict: String = PASS
    /**
     * A UI task may request an intent classification before its first tool call. Without a light model,
     * this fixture answers ACT by default without consuming a scripted turn. Set READ or DISCUSS to test
     * another classification, or null to handle the request through the normal script.
     */
    @Volatile var intent: String? = "ACT"

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        // Auxiliary requests (titles, summaries, intent, review, scoring and planning) do not consume script turns.
        if (!SideCalls.isMain(system)) {
            fun text(t: String) = ModelReply(listOf(Part.Text(t)), StopReason.EndTurn, null)
            when {
                SideCalls.isRole(system, "verifier") -> { verifierRequests.incrementAndGet(); return text(verdict) }
                SideCalls.isRole(system, "stop_summary") -> { summaryRequests.incrementAndGet(); return text(stopSummary) }
                // intent 设为 null 时判意图那一问交给测试来喂
                SideCalls.isRole(system, "intent_gate") -> intent?.let { return text(it) }
                else -> return text(SideCalls.reply(system))
            }
        }
        messages.asSequence()
            .filter { it.role == Role.Tool }
            .flatMap { it.parts.asSequence() }
            .filterIsInstance<Part.ToolResult>()
            .filterNot { it.isError }
            .forEach { successfulToolCallIds += it.callId }
        calls.send(Call(n.incrementAndGet(), messages))
        val parts = replies.receive()
        return ModelReply(parts, if (parts.any { it is Part.ToolCall }) StopReason.ToolUse else StopReason.EndTurn, null)
    }

    /** [say] is narration shown beneath the step. */
    fun feed(name: String, args: String = "{}", say: String? = null) =
        replies.trySend(listOfNotNull(say?.let { Part.Text(it) }, Part.ToolCall("c${n.get()}", name, args)))

    /**
     * Script an explicit task completion referencing earlier successful tool calls.
     * This deliberately does not convert [answer] replies or narration into completion.
     */
    fun finishTask(summary: String, vararg evidenceCallNumbers: Int) {
        require(evidenceCallNumbers.isNotEmpty()) { "finish_task requires at least one evidence call" }
        val evidence = evidenceCallNumbers.map { callNumber ->
            require(callNumber > 0) { "evidence call numbers must be positive" }
            "c$callNumber".also { callId ->
                require(callId in successfulToolCallIds) { "No successful tool result for evidence call $callId" }
            }
        }
        val args = JSONObject()
            .put("summary", summary)
            .put("evidence", JSONArray(evidence))
            .toString()
        feed("finish_task", args)
    }

    /** A raw text-only reply for tests that explicitly exercise text handling. */
    fun answer(text: String) = replies.trySend(listOf(Part.Text(text)))

    companion object {
        const val PASS = """{"checks": [{"criterion": "The screen shows the requested result", "status": "met", "quote": null}], "verdict": "pass", "reason": "script"}"""
        const val CANNOT_VERIFY = """{"checks": [{"criterion": "The screen shows the requested result", "status": "unknown", "quote": null}], "verdict": "cannot_verify", "reason": "script: result unavailable"}"""
    }

    fun awaitCall(): Call = runBlocking {
        withTimeoutOrNull(30_000) { calls.receive() } ?: error("model not called; task state ${DeviceTaskState.state.value}")
    }
}
