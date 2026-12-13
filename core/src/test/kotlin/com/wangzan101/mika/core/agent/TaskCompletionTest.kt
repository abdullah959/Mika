package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunSink
import com.wangzan101.mika.core.tool.FakeScreen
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

    @Test fun explicitFinishEndsWithoutAnotherModelRequest() = runTest {
        val m = FakeModel(call("apps", "phone_list_apps"), finish())
        assertTrue(loop(m).run("List installed apps") is TaskState.Succeeded)
        assertEquals(2, m.requests.size)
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
        assertTrue(loop(m).run("List installed apps") is TaskState.Failed)
        assertEquals(4, m.requests.size)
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
        assertEquals(6, m.requests.size)
    }

    @Test fun progressOnlyCallsCannotAvoidNarrationCap() = runTest {
        val m = FakeModel(call("progress", "task_progress", """{"complete":true}"""), repeatLast = true)
        assertTrue(loop(m).run("List installed apps") is TaskState.Failed)
        assertEquals(4, m.requests.size)
    }
}
