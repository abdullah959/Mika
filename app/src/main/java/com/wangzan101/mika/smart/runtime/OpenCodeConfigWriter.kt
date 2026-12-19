package com.wangzan101.mika.smart.runtime

import android.content.Context
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.net.URI

/** Non-secret custom provider details. The API key is kept separately in [OpenCodeCustomProvider]. */
data class OpenCodeCustomProviderConfig(
    val baseUrl: String,
    val modelId: String,
    val contextTokens: Int = OpenCodeConfigWriter.CUSTOM_MODEL_CONTEXT,
    val outputTokens: Int = OpenCodeConfigWriter.CUSTOM_MODEL_OUTPUT,
)

/** Full custom provider entry, including the API key only in memory / encrypted storage. */
data class OpenCodeCustomProvider(
    val config: OpenCodeCustomProviderConfig,
    val apiKey: String,
)

/**
 * Writes `files/opencode/config/opencode.json` atomically before each OpenCode start.
 *
 * Secrets are never written as plaintext: a custom provider's key is referenced with
 * `{env:NUSA_OC_CUSTOM_API_KEY}` and supplied only through the child process environment.
 */
object OpenCodeConfigWriter {
    const val CUSTOM_PROVIDER_ID = "nusa-custom"
    const val CUSTOM_KEY_ENV = "NUSA_OC_CUSTOM_API_KEY"
    const val CUSTOM_PACKAGE = "@opencode/ai/providers/openai-compatible"
    /**
     * Default limits for the generic custom provider model.
     *
     * OpenCode sends `max_completion_tokens` from `limit.output`, and free / on-demand providers
     * with a per-minute output ceiling refuse a bigger request before the model answers
     * (Groq: `provider.rate-limit`, "on output tokens per minute (OTPM): Limit 1000"). The default
     * therefore stays under that ceiling; the diagnostics screen lets the user raise it when their
     * own provider allows more.
     */
    const val CUSTOM_MODEL_CONTEXT = 131_072
    const val CUSTOM_MODEL_OUTPUT = 512
    const val MIN_CUSTOM_MODEL_CONTEXT = 1_024
    const val MAX_CUSTOM_MODEL_CONTEXT = 4_194_304
    const val MIN_CUSTOM_MODEL_OUTPUT = 16
    const val MAX_CUSTOM_MODEL_OUTPUT = 131_072

    /**
     * Below this the saved context window is accepted (the user may know their provider's real
     * limit) but flagged: a 10 000-token window for a modern model starves normal chats.
     * 1.0.12 saved 10 000 for DeepSeek via TokenRouter; the safe default is 131 072.
     */
    const val WARN_SMALL_CONTEXT = 32_768
    private val pretty = Json { prettyPrint = true }
    private val modelIdPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,199}$")

    fun customModelRef(modelId: String): String = "$CUSTOM_PROVIDER_ID/$modelId"

    fun validateBaseUrl(raw: String): String {
        val v = raw.trim()
        require(v.isNotEmpty()) { "Base URL is required." }
        require(v.length <= 500) { "Base URL is too long." }
        require(v.none { it.isWhitespace() || it.isISOControl() }) { "Base URL must not contain spaces or control characters." }
        val uri = runCatching { URI(v) }.getOrElse { throw IllegalArgumentException("Base URL is not a valid URL.") }
        require(uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) { "Base URL must start with https:// or http://." }
        require(!uri.host.isNullOrBlank()) { "Base URL needs a host name." }
        require(uri.userInfo == null) { "Put credentials only in the API key field, not in the base URL." }
        return v
    }

    fun validateModelId(raw: String): String {
        val v = raw.trim()
        require(v.isNotEmpty()) { "Model ID is required." }
        require(modelIdPattern.matches(v)) { "Model ID may use letters, digits, and . _ : / - (max 200 characters)." }
        return v
    }

    fun validateApiKey(raw: String): String {
        val v = raw.trim()
        require(v.isNotEmpty()) { "API key is required." }
        require(v.length <= 4096) { "API key is too long." }
        require(v.none { it == '\u0000' || it == '\n' || it == '\r' }) { "API key must be a single line." }
        return v
    }

    /** Context window in tokens; OpenCode keeps the request inside it. */
    fun validateContextTokens(value: Int): Int {
        require(value in MIN_CUSTOM_MODEL_CONTEXT..MAX_CUSTOM_MODEL_CONTEXT) {
            "Context window must be between $MIN_CUSTOM_MODEL_CONTEXT and $MAX_CUSTOM_MODEL_CONTEXT tokens."
        }
        return value
    }

    /** A saved value the user probably did not mean (a 10 000 window starves normal chats). */
    fun contextWarning(value: Int): String? = when {
        value < WARN_SMALL_CONTEXT ->
            "Context window $value is small; chats will cut off early. Most current models use " +
                "$CUSTOM_MODEL_CONTEXT. Leave it unless your provider documents $value."
        else -> null
    }

    /** Answer size in tokens; OpenCode sends it as `max_completion_tokens`. */
    fun validateOutputTokens(value: Int): Int {
        require(value in MIN_CUSTOM_MODEL_OUTPUT..MAX_CUSTOM_MODEL_OUTPUT) {
            "Max output tokens must be between $MIN_CUSTOM_MODEL_OUTPUT and $MAX_CUSTOM_MODEL_OUTPUT."
        }
        return value
    }

    /** Saved value or the safe default when it is missing or out of range (old or damaged file). */
    fun contextTokensOrDefault(value: Int?): Int =
        if (value != null && value in MIN_CUSTOM_MODEL_CONTEXT..MAX_CUSTOM_MODEL_CONTEXT) value else CUSTOM_MODEL_CONTEXT

    /** Saved value or the safe default when it is missing or out of range (old or damaged file). */
    fun outputTokensOrDefault(value: Int?): Int =
        if (value != null && value in MIN_CUSTOM_MODEL_OUTPUT..MAX_CUSTOM_MODEL_OUTPUT) value else CUSTOM_MODEL_OUTPUT

    fun buildJson(config: OpenCodeConfig): JsonObject = buildJsonObject {
        put("\$schema", "https://opencode.ai/config.json")
        put("update", "disable")
        put("model", config.model)
        val custom = config.customProvider
        if (custom != null) {
            val baseUrl = validateBaseUrl(custom.baseUrl)
            val modelId = validateModelId(custom.modelId)
            putJsonObject("providers") {
                putJsonObject(CUSTOM_PROVIDER_ID) {
                    put("name", "Nusa custom provider")
                    putJsonArray("env") { add(JsonPrimitive(CUSTOM_KEY_ENV)) }
                    put("package", CUSTOM_PACKAGE)
                    putJsonObject("settings") {
                        put("baseURL", baseUrl)
                        put("apiKey", "{env:$CUSTOM_KEY_ENV}")
                    }
                    putJsonObject("models") {
                        putJsonObject(modelId) {
                            put("name", modelId)
                            putJsonObject("limit") {
                                put("context", validateContextTokens(custom.contextTokens))
                                put("output", validateOutputTokens(custom.outputTokens))
                            }
                        }
                    }
                }
            }
        }
    }

    fun render(config: OpenCodeConfig): String =
        pretty.encodeToString(JsonElement.serializer(), buildJson(config)) + "\n"

    fun write(file: File, config: OpenCodeConfig) {
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, render(config), durable = true)
    }
}

data class OpenCodeConfig(
    val model: String,
    val customProvider: OpenCodeCustomProviderConfig? = null,
)

/** Encrypted custom-provider entry in `files/opencode/custom-provider.bin` (AES-GCM via Android Keystore). */
class OpenCodeCustomProviderStore(
    private val file: File,
    private val cipher: KeyCipher,
) {
    fun load(): OpenCodeCustomProvider? {
        if (!file.isFile) return null
        return runCatching {
            val text = String(cipher.decrypt(file.readBytes()), Charsets.UTF_8)
            val o = Json.parseToJsonElement(text).jsonObject
            val baseUrl = o["baseUrl"]?.jsonPrimitive?.contentOrNull ?: return null
            val modelId = o["modelId"]?.jsonPrimitive?.contentOrNull ?: return null
            val apiKey = o["apiKey"]?.jsonPrimitive?.contentOrNull ?: return null
            OpenCodeCustomProvider(
                OpenCodeCustomProviderConfig(
                    OpenCodeConfigWriter.validateBaseUrl(baseUrl),
                    OpenCodeConfigWriter.validateModelId(modelId),
                    // Files written before the limits existed keep the safe defaults.
                    OpenCodeConfigWriter.contextTokensOrDefault((o["contextTokens"] as? JsonPrimitive)?.intOrNull),
                    OpenCodeConfigWriter.outputTokensOrDefault((o["outputTokens"] as? JsonPrimitive)?.intOrNull),
                ),
                OpenCodeConfigWriter.validateApiKey(apiKey),
            )
        }.getOrNull()
    }

    fun save(provider: OpenCodeCustomProvider) {
        val baseUrl = OpenCodeConfigWriter.validateBaseUrl(provider.config.baseUrl)
        val modelId = OpenCodeConfigWriter.validateModelId(provider.config.modelId)
        val apiKey = OpenCodeConfigWriter.validateApiKey(provider.apiKey)
        val contextTokens = OpenCodeConfigWriter.validateContextTokens(provider.config.contextTokens)
        val outputTokens = OpenCodeConfigWriter.validateOutputTokens(provider.config.outputTokens)
        val json = buildJsonObject {
            put("baseUrl", baseUrl)
            put("modelId", modelId)
            put("apiKey", apiKey)
            put("contextTokens", contextTokens)
            put("outputTokens", outputTokens)
        }.toString()
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, cipher.encrypt(json.toByteArray(Charsets.UTF_8)), durable = true)
    }

    fun clear() {
        runCatching { file.delete() }
    }

    companion object {
        fun create(context: Context, dirs: OpenCodeDirs): OpenCodeCustomProviderStore =
            OpenCodeCustomProviderStore(dirs.customProviderFile, KeystoreKeyCipher("mika-opencode-custom"))
    }
}
