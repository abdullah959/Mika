package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.Usage
import com.wangzan101.mika.settings.AesGcmKeyCipher
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.connect
import com.wangzan101.mika.settings.ensureConfigId
import com.wangzan101.mika.voice.model.VoiceSelections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

/** 聊天页前台用主模型(全局或对话自己的),不再被通话/语音的 Think 默认 Light 抢走。 */
class DeskModelChatTest {
    @get:Rule val tmp = TemporaryFolder()

    private val mainModel = "minimaxai/minimax-m3.1-flash"
    private val lightModel = "nvidia/nemotron-3.5-bolt-e4b"
    private val otherMain = "nvidia/nemotron-3-ultra-550b-a55b"

    private fun caps(tools: Boolean = true) = Capabilities(toolCalls = tools, vision = false, contextTokens = 64_000, reasoning = false)

    private fun store(): ProviderStore {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return ProviderStore(tmp.root, AesGcmKeyCipher { key }) { cfg, _, _, _ ->
            object : ChatModel {
                override val name: String get() = cfg.model
                override val capabilities: Capabilities get() = cfg.capabilities
                override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) =
                    ModelReply(emptyList(), StopReason.EndTurn, Usage(0, 0))
            }
        }
    }

    private fun ProviderStore.connectNvidia() = connect(
        "Nvidia", ProviderConfig.Kind.OpenAiCompat, "https://integrate.api.nvidia.com/v1", "k",
        listOf(ListedModel(mainModel), ListedModel(lightModel), ListedModel(otherMain)),
    )

    @Test fun chatDeskUsesMainModelEvenWhenCallsPreferLight() {
        val s = store()
        val p = s.connectNvidia()
        assertTrue(s.use(ModelRole.Main, p.id, mainModel, caps()))
        assertTrue(s.use(ModelRole.Light, p.id, lightModel, caps()))
        val voice = VoiceSelections()
        assertEquals("calls still follow the Think choice", lightModel, resolveDeskModel(s, voice)?.name)
        assertEquals("chat must not be pinned to the light model", mainModel, resolveChatDeskModel(s, voice)?.name)
    }

    @Test fun chatDeskFollowsConversationModelSwitch() {
        val s = store()
        val p = s.connectNvidia()
        assertTrue(s.use(ModelRole.Main, p.id, mainModel, caps()))
        assertTrue(s.use(ModelRole.Light, p.id, lightModel, caps()))
        val otherId = s.ensureConfigId(p.id, otherMain, caps())!!
        assertEquals(otherMain, resolveChatDeskModel(s, VoiceSelections(), mainOverride = ModelChoice.Model(otherId))?.name)
    }

    @Test fun chatDeskFollowsGlobalMainChange() {
        val s = store()
        val p = s.connectNvidia()
        assertTrue(s.use(ModelRole.Main, p.id, mainModel, caps()))
        assertEquals(mainModel, resolveChatDeskModel(s, VoiceSelections())?.name)
        assertTrue(s.use(ModelRole.Main, p.id, otherMain, caps()))
        assertEquals(otherMain, resolveChatDeskModel(s, VoiceSelections())?.name)
    }
}
