package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunSink
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.run.RunInbox
import com.wangzan101.mika.core.run.RunInput
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.screen.uistate.UiElement
import com.wangzan101.mika.core.safety.gate.ConfirmationGate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskCompletionTest {
    private fun text(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
    private fun call(id: String, name: String, args: String = "{}") =
        ModelReply(listOf(Part.ToolCall(id, name, args)), StopReason.ToolUse, null)
    private fun finish(evidence: String = "apps") = call("finish", "finish_task",
        """{"summary":"Listed installed apps.","evidence":["$evidence"]}""")
    private fun loop(model: com.wangzan101.mika.core.model.ChatModel, events: MutableList<RunEvent> = mutableListOf(), maxSteps: Int = 10) =
        AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", maxSteps = maxSteps,
            reviewFinalAnswer = false, explicitTaskCompletion = true, sink = object : RunSink {
                override fun event(e: RunEvent) { events += e }
            })

    @Test fun narrationContinuesThroughActionToExplicitFinish() = runTest {
        val m = FakeModel(text("I'm digging into it."), call("apps", "phone_list_apps"), finish())
        val events = mutableListOf<RunEvent>()
        val result = loop(m, events).run("List installed apps")
        assertTrue(result is TaskState.Succeeded)
        assertEquals("Listed installed apps.", (result as TaskState.Succeeded).answer)
        assertEquals(3, m.requests.size)
        assertTrue(events.any { it is RunEvent.ToolResult && it.tool == "phone_list_apps" })
        assertTrue(m.offeredTools.first().contains("finish_task"))
    }

    @Test fun plainFinalAnswerAfterWorkAutoFinishes() = runTest {
        val m = FakeModel(call("apps", "phone_list_apps"), text("Listed installed apps."))
        val events = mutableListOf<RunEvent>()
        val result = loop(m, events).run("List installed apps")
        assertTrue(result is TaskState.Succeeded)
        assertEquals("Listed installed apps.", (result as TaskState.Succeeded).answer)
        assertEquals(2, m.requests.size)
        assertTrue(events.any { it is RunEvent.State && it.name == "auto_finish" })
    }

    @Test fun scriptRewriteRoundRecordsAutoFinishOnlyOnce() = runTest {
        // User writes Banglish (Latin); first final answer in Bangla script is sent back for a
        // rewrite, and auto_finish must be recorded only for the accepted answer, not twice.
        val bangla = "আপনার ফোনে অনেকগুলো অ্যাপ ইনস্টল করা আছে এবং সবগুলো অ্যাপ ঠিকমতো কাজ করছে এখন কোনো সমস্যা ছাড়াই প্রতিদিন ব্যবহার করা যাচ্ছে সহজে"
        val m = FakeModel(call("apps", "phone_list_apps"), text(bangla), text("Phone e app ache, list kore dilam."))
        val events = mutableListOf<RunEvent>()
        val result = loop(m, events).run("phone e koyta app ache bolo ekhon")
        assertTrue(result is TaskState.Succeeded)
        assertEquals(3, m.requests.size)
        assertEquals(1, events.count { it is RunEvent.State && it.name == "auto_finish" })
    }

    @Test fun explicitFinishEndsWithoutAnotherModelRequest() = runTest {
        val m = FakeModel(call("apps", "phone_list_apps"), finish())
        val events = mutableListOf<RunEvent>()
        assertTrue(loop(m, events).run("List installed apps") is TaskState.Succeeded)
        assertEquals(2, m.requests.size)
        val finishEvent = events.filterIsInstance<RunEvent.ToolResult>().single { it.callId == "finish" }
        assertEquals(JsonPrimitive(true), Json.parseToJsonElement(finishEvent.resultJson).jsonObject["ok"])
    }

    @Test fun fourthNarrationEscalatesWithoutClaimingCompletion() = runTest {
        val m = FakeModel(text("I will check that."), repeatLast = true)
        val events = mutableListOf<RunEvent>()
        val result = loop(m, events).run("List installed apps")
        assertTrue(result is TaskState.Failed)
        assertEquals(4, m.requests.size)
        assertTrue((result as TaskState.Failed).reason.contains("no progress", ignoreCase = true))
        assertTrue(events.any { it is RunEvent.State && it.name == "task_stalled" })
    }

    @Test fun unsupportedEvidenceCannotFinish() = runTest {
        val m = FakeModel(finish("invented"), repeatLast = true)
        val events = mutableListOf<RunEvent>()
        assertTrue(loop(m, events).run("List installed apps") is TaskState.Failed)
        assertEquals(4, m.requests.size)
        val finishEvent = events.filterIsInstance<RunEvent.ToolResult>().first { it.callId == "finish" }
        assertEquals(JsonPrimitive(false), Json.parseToJsonElement(finishEvent.resultJson).jsonObject["ok"])
    }

    @Test fun narrationAtStepLimitCannotBecomeSuccessInCloseout() = runTest {
        val m = FakeModel(text("I'm still checking."), repeatLast = true)
        val result = loop(m, maxSteps = 1).run("List installed apps")
        assertTrue(result is TaskState.Failed)
    }

    @Test fun stuckModelRequestSurfacesTimeout() = runTest {
        val m = object : com.wangzan101.mika.core.model.ChatModel {
            override val capabilities = com.wangzan101.mika.core.model.Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<com.wangzan101.mika.core.model.Message>, tools: List<com.wangzan101.mika.core.model.ToolSpec>): ModelReply = awaitCancellation()
        }
        val events = mutableListOf<RunEvent>()
        val result = loop(m, events).run("List installed apps")
        assertTrue(result is TaskState.Failed)
        assertEquals(FailKind.TimeLimit, (result as TaskState.Failed).kind)
        assertTrue(events.any { it is RunEvent.State && it.name == "task_stalled" })
    }

    @Test fun legacyReviewedAnswerRemainsAvailable() = runTest {
        val m = FakeModel(text("Hello."))
        val result = AgentLoop(m, toolDispatcher(FakeScreen()), "BASE").run("Hello")
        assertTrue(result is TaskState.Succeeded)
        assertEquals(1, m.requests.size)
    }

    @Test fun readOnlyConditionCheckJsonCanFinishWithoutToolEvidence() = runTest {
        val json = """{"met":false,"value":"temperature=18C","evidence":"No change from baseline"}"""
        val m = FakeModel(text(json))
        val result = AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", reviewFinalAnswer = false).run("Return the condition check JSON")
        assertTrue(result is TaskState.Succeeded)
        assertEquals(json, (result as TaskState.Succeeded).answer)
        assertEquals(1, m.requests.size)
    }

    @Test fun questionWaitsForOwnerInsteadOfWatchdogTimingOut() = runTest {
        val m = FakeModel(call("question", "ask_user", """{"prompt":"Which app list do you need?"}"""),
            call("apps", "phone_list_apps"), finish())
        val agent = loop(m)
        val pending = async { agent.run("List installed apps") }
        runCurrent()
        assertTrue(agent.state.value is TaskState.WaitingInput)
        assertTrue(agent.answerInput("All installed apps"))
        assertTrue(pending.await() is TaskState.Succeeded)
    }

    @Test fun actionResetsNarrationBudget() = runTest {
        val m = FakeModel(text("Checking."), text("Checking."), text("Checking."),
            call("apps", "phone_list_apps"), text("Preparing the result."), finish())
        assertTrue(loop(m).run("List installed apps") is TaskState.Succeeded)
        // The plain-text answer after the action auto-finishes, so no finish_task round follows.
        assertEquals(5, m.requests.size)
    }

    @Test fun progressOnlyCallsCannotAvoidNarrationCap() = runTest {
        val m = FakeModel(call("progress", "task_progress", """{"complete":true}"""), repeatLast = true)
        assertTrue(loop(m).run("List installed apps") is TaskState.Failed)
        assertEquals(4, m.requests.size)
    }

    @Test fun steeringBetweenStepsRejectsEarlierEvidence() = runTest {
        val inbox = RunInbox()
        var steered = false
        val sink = object : RunSink {
            override fun event(e: RunEvent) {
                if (!steered && e is RunEvent.ToolResult && e.callId == "apps") {
                    steered = true
                    runBlocking { inbox.send(RunInput.Steer("revision", "List only system apps instead")) }
                }
            }
        }
        val model = FakeModel(call("apps", "phone_list_apps"), finish(), repeatLast = true)
        val agent = AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", maxSteps = 8,
            reviewFinalAnswer = false, explicitTaskCompletion = true, sink = sink)
        val result = agent.run(RunSpec(RunId("steer-between"), "List installed apps", "thread"), inbox)
        assertTrue(steered)
        assertTrue("Old evidence must not finish a revised request: $result", result is TaskState.Failed)
    }

    @Test fun interruptedRequestRejectsEarlierEvidence() = runTest {
        val inbox = RunInbox()
        val entered = CompletableDeferred<Unit>()
        var cancelled = false
        var requests = 0
        val model = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
                when (++requests) {
                    1 -> call("apps", "phone_list_apps")
                    2 -> { entered.complete(Unit); try { awaitCancellation() } finally { cancelled = true } }
                    else -> finish()
                }
        }
        val agent = loop(model, maxSteps = 8)
        val pending = async { agent.run(RunSpec(RunId("steer-interrupted"), "List installed apps", "thread"), inbox) }
        entered.await()
        inbox.send(RunInput.Steer("revision", "List only system apps instead"))
        val result = pending.await()
        assertTrue(cancelled)
        assertTrue("Interrupted request must invalidate previous evidence: $result", result is TaskState.Failed)
    }

    private fun batch(vararg steps: String) = call("batch", "do_steps", """{"steps":[${steps.joinToString(",")}]}""")
    private fun batchLoop(model: ChatModel, screen: ScreenPort = FakeScreen(), events: MutableList<RunEvent> = mutableListOf()) =
        AgentLoop(model, toolDispatcher(screen), "BASE", maxSteps = 8, flags = SpeedFlags(batchSteps = true),
            confirmations = ConfirmationGate(), reviewFinalAnswer = false, explicitTaskCompletion = true,
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } })

    @Test fun failedBatchCannotFinishUsingSuccessfulPrefix() = runTest {
        val model = FakeModel(batch("""{"tool":"phone_back","args":{}}""",
            """{"tool":"phone_back","args":{},"expect":"Never present","timeout_s":1}"""), finish("batch"), repeatLast = true)
        val events = mutableListOf<RunEvent>()
        val result = batchLoop(model, events = events).run("Go back twice and check the result")
        val batchResult = events.filterIsInstance<RunEvent.ToolResult>().single { it.callId == "batch" }
        assertEquals(JsonPrimitive(false), Json.parseToJsonElement(batchResult.resultJson).jsonObject["ok"])
        assertTrue("Failed batch must not be completion evidence: $result", result is TaskState.Failed)
    }

    @Test fun permissionBlockedBatchCannotFinishUsingSuccessfulPrefix() = runTest {
        val screen = object : ScreenPort by FakeScreen() {
            private fun shown() = ScreenSnapshot("checkout", "com.shop", listOf(
                UiElement("@e1", "button", "Pay now", 972, 2280, listOf(800, 900, 999, 999), null, true, false, false)
            ), 1080, 2400)
            override suspend fun snapshot() = shown()
            override suspend fun peek() = shown()
        }
        val model = FakeModel(batch("""{"tool":"phone_back","args":{}}""",
            """{"tool":"phone_tap","args":{"x":900,"y":950}}"""), finish("batch"), repeatLast = true)
        val events = mutableListOf<RunEvent>()
        val result = batchLoop(model, screen, events).run("Go back and submit the order")
        val batchResult = events.filterIsInstance<RunEvent.ToolResult>().single { it.callId == "batch" }
        assertEquals(JsonPrimitive("confirmation_required"), Json.parseToJsonElement(batchResult.resultJson).jsonObject["error"])
        assertTrue("Permission-blocked batch must not be completion evidence: $result", result is TaskState.Failed)
    }

    @Test fun successfulBatchCanFinish() = runTest {
        val model = FakeModel(batch("""{"tool":"phone_back","args":{}}"""), finish("batch"))
        assertTrue(batchLoop(model).run("Go back") is TaskState.Succeeded)
    }

    @Test fun answerOnlyTaskFinishesWithNoToolNeededReason() = runTest {
        val m = FakeModel(call("finish", "finish_task",
            """{"summary":"Dhaka is the capital of Bangladesh.","evidence":[],"no_tool_needed":"Plain knowledge question; no tool required."}"""))
        val result = loop(m).run("What is the capital of Bangladesh?")
        assertTrue(result is TaskState.Succeeded)
        assertEquals("Dhaka is the capital of Bangladesh.", (result as TaskState.Succeeded).answer)
        assertEquals(1, m.requests.size)
    }

    @Test fun answerOnlyFinishWithoutReasonIsRepaired() = runTest {
        val m = FakeModel(call("finish", "finish_task",
            """{"summary":"Dhaka.","evidence":[]}"""))
        val result = loop(m).run("What is the capital of Bangladesh?")
        assertTrue(result is TaskState.Succeeded)
        assertEquals("Dhaka.", (result as TaskState.Succeeded).answer)
        assertEquals(1, m.requests.size)
    }

    @Test fun emptyFinishArgsAreRepairedFromReplyTextAndRealEvidence() = runTest {
        val m = FakeModel(call("apps", "phone_list_apps"),
            ModelReply(listOf(Part.Text("Listed installed apps."),
                Part.ToolCall("finish", "finish_task", "{}")), StopReason.ToolUse, null))
        val result = loop(m).run("List installed apps")
        assertTrue(result is TaskState.Succeeded)
        assertEquals("Listed installed apps.", (result as TaskState.Succeeded).answer)
        assertEquals(2, m.requests.size)
    }

    @Test fun repairedFinishFillsLatestEvidenceAndRejectsInventedOnly() {
        val ok = Json.parseToJsonElement("""{"ok":true}""").jsonObject
        val completion = TaskCompletion()
        for (i in 1..40) {
            val c = Part.ToolCall("e$i", "phone_list_apps", "{}")
            completion.actionExecuted(c.name)
            completion.observed(c, ok)
        }
        val filled = completion.repaired(Part.ToolCall("finish", "finish_task", "{}"), "All done.")
        assertEquals("All done.", filled?.summary)
        assertEquals((9..40).map { "e$it" }, filled?.evidence)
        // Invented-only evidence is rejected even though real evidence exists to fill from.
        assertNull(completion.repaired(Part.ToolCall("finish", "finish_task",
            """{"summary":"Done","evidence":["invented"]}"""), ""))
        // A real ID beside an invented one keeps the real one.
        assertEquals(listOf("e40"), completion.repaired(Part.ToolCall("finish", "finish_task",
            """{"summary":"Done","evidence":["invented","e40"]}"""), "")?.evidence)
    }

    @Test fun repairedFinishAnswerOnlyAndNoEvidenceCases() {
        val answerOnly = TaskCompletion()
        assertEquals(TaskCompletion.Repaired("Dhaka.", emptyList()),
            answerOnly.repaired(Part.ToolCall("finish", "finish_task", """{"summary":"Dhaka."}"""), ""))
        assertEquals(TaskCompletion.Repaired("Dhaka.", emptyList()),
            answerOnly.repaired(Part.ToolCall("finish", "finish_task", "{}"), "Dhaka."))
        assertNull(answerOnly.repaired(Part.ToolCall("finish", "finish_task", "{}"), ""))
        val worked = TaskCompletion()
        worked.actionExecuted("phone_list_apps")
        assertNull("Work with no successful evidence cannot finish",
            worked.repaired(Part.ToolCall("finish", "finish_task",
                """{"summary":"Listed.","evidence":[]}"""), ""))
    }

    @Test fun successfulWaitCallsAreNotCompletionEvidence() {
        for (tool in listOf("phone_wait", "phone_event", "web_wait_for", "wait")) {
            val completion = TaskCompletion()
            completion.observed(Part.ToolCall("idle", tool, "{}"), Json.parseToJsonElement("""{"ok":true}""").jsonObject)
            val finish = Part.ToolCall("finish", "finish_task", """{"summary":"Done","evidence":["idle"]}""")
            assertNull("$tool is not evidence of completing work", completion.summary(finish))
        }
    }

    @Test fun steeringInterruptingBatchCannotUseCompletedPrefixAsEvidence() = runTest {
        val inbox = RunInbox()
        val events = mutableListOf<RunEvent>()
        var sent = false
        val sink = object : RunSink {
            override fun event(e: RunEvent) {
                events += e
                if (!sent && e is RunEvent.ToolResult && e.source == "batch" && e.callId == "batch.1") {
                    sent = true
                    runBlocking { inbox.send(RunInput.Steer("revision", "Stop and list current results")) }
                }
            }
        }
        val model = FakeModel(batch("""{"tool":"phone_back","args":{}}""",
            """{"tool":"phone_back","args":{}}"""), finish("batch"), repeatLast = true)
        val agent = AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", maxSteps = 8,
            flags = SpeedFlags(batchSteps = true), confirmations = ConfirmationGate(), reviewFinalAnswer = false,
            explicitTaskCompletion = true, sink = sink)
        val result = agent.run(RunSpec(RunId("steer-batch"), "Go back twice", "thread"), inbox)
        val outerBatch = events.single { it is RunEvent.ToolResult && it.callId == "batch" } as RunEvent.ToolResult
        val json = Json.parseToJsonElement(outerBatch.resultJson).jsonObject
        assertEquals(JsonPrimitive(false), json["ok"])
        assertTrue(sent)
        assertTrue("Interrupted batch must not qualify as complete: $result", result is TaskState.Failed)
    }
}
