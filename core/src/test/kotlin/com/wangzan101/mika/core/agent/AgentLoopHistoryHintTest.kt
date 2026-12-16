package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunRecords
import com.wangzan101.mika.core.run.record.RunSummary
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.testing.answerReply
import com.wangzan101.mika.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopHistoryHintTest {
    private var recordedEvents: List<RunEvent> = emptyList()
    private val records = object : RunRecords {
        override suspend fun summary(runId: String) = RunSummary(runId, "goal", startedAtMs = 0)
        override suspend fun events(runId: String) = recordedEvents
    }

    private fun firstMessage(prior: List<Turn>, withRecords: Boolean, events: List<RunEvent> = emptyList()): String {
        recordedEvents = events
        val model = FakeModel(answerReply("好的"))
        val tools = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("now"), "继续", "thread", priorTurns = prior),
            runRecords = records.takeIf { withRecords })
        runBlocking { AgentLoop(model, tools, "B").run("继续", prior) }
        return model.requests.first().withoutRuntime().first().plainText()
    }

    @Test fun earlierTurnsMentionTheHistoryToolWhenRecordsCanBeRead() {
        val prior = listOf(Turn("查三家店的价格", "已取消", "cancelled", runId = "run-a"))
        val hint = Feedback.format("history_hint", "turns" to "").trim()
        val text = firstMessage(prior, withRecords = true)
        assertTrue(text.startsWith(Conversation.HEADER))
        assertTrue(text.endsWith(hint))
        assertFalse(firstMessage(prior, withRecords = false).contains(hint))
        // 之前的轮次都没记过运行:不提
        assertFalse(firstMessage(listOf(Turn("你好", "你好!", "succeeded")), withRecords = true).contains(hint))
    }

    /** 上一轮调过的工具直接写进上文:只数模型直接调的,finish_task 和批/脚本子步不算,追问时照清单答。 */
    @Test fun earlierTurnsListPreviousRunToolCalls() {
        fun result(step: Int, tool: String, source: String = "model") =
            RunEvent.ToolResult(0, step, tool, "{}", null, null, source = source)
        val prior = listOf(Turn("打开设置看看", "好了", "succeeded", runId = "run-a"))
        val text = firstMessage(prior, withRecords = true, events = listOf(
            result(1, "phone_observe"), result(2, "phone_tap"), result(3, "phone_observe"),
            result(4, "finish_task"), result(5, "run_command", source = "batch"),
            result(6, "web_tap", source = "script"), result(7, "phone_tap", source = "replay"),
        ))
        assertTrue(text, "3 total \u2014 phone_observe \u00d72, phone_tap." in text)
        assertTrue(text, "answer directly from this list" in text)
        assertTrue(text, "do not call tools just to recount it" in text)
        for (absent in listOf("finish_task", "run_command", "web_tap")) assertFalse(absent, absent in text)
        // 没有运行记录可读:不注入清单,也不谎报 0 次
        assertFalse(firstMessage(prior, withRecords = false).contains("Tool calls in the most recent earlier run"))
        // 记录在、那轮一次工具都没调:明说 0
        assertTrue(firstMessage(prior, withRecords = true).contains("0 total \u2014 none."))
    }
}
