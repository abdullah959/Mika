package com.wangzan101.mika.chat

import android.content.Context

/**
 * How long answers should be, chosen with the Short / Medium / Long control in the chat bar.
 *
 * The choice is kept per chat and as a global default for new chats (see [AnswerLengthStore]).
 * It reaches the model only through the system prompt ([directive] appended by the task prompt
 * assembly and by the front-desk brain), never by editing the user's message, so the visible
 * history and the conversation title stay exactly what the user typed.
 *
 * Length governs how much is written, not how much work is done: tool use and task completeness
 * are explicitly out of scope in every directive.
 */
enum class AnswerLength(
    /** Stable value written to preferences; never rename these. */
    val storageValue: String,
    /** Soft ceiling for the final answer, in words. The directive states it as a budget. */
    val maxAnswerWords: Int,
) {
    SHORT("short", 80),
    MEDIUM("medium", 300),
    LONG("long", 1200),
    ;

    /** System-prompt section that makes this length actually happen. English only, by design. */
    fun directive(): String = when (this) {
        SHORT -> """
            ## Answer length: Short
            The user chose Short answers. This controls how much you write, never how much work you do:
            still use tools and finish the task completely.
            - Final answer: at most about $maxAnswerWords words, ideally 1-3 short sentences. Lead with the answer or result.
            - No preamble, no recap of the request, no closing offers, no headings, and no bullet list unless the user asked for a list or the answer is unusable without one.
            - Progress notes while working: one short phrase each, only when something actually changes.
            - If essential detail would be lost, give the short answer first and name the one thing worth asking about; do not smuggle in the long version.
            - Self-check before finishing: if the draft is longer than the budget, cut it down instead of sending it as is. Code, quoted text, and data the user explicitly asked for are exempt from the word budget, but keep any explanation around them this short.
        """.trimIndent()
        MEDIUM -> """
            ## Answer length: Medium
            The user chose Medium answers. This controls how much you write, never how much work you do:
            still use tools and finish the task completely.
            - Final answer: at most about $maxAnswerWords words. Lead with the answer or result, then the few points that matter.
            - Use a short bullet list or a heading only when it genuinely makes the answer easier to scan; plain paragraphs are fine.
            - No preamble, no recap of the request, and no padding. Mention caveats only when they change what the user should do.
            - Progress notes while working: brief, one line each.
            - Self-check before finishing: remove anything that repeats an earlier point or does not help the user act on the answer. Code, quoted text, and data the user explicitly asked for are exempt from the word budget, but keep any explanation around them within it.
        """.trimIndent()
        LONG -> """
            ## Answer length: Long
            The user chose Long answers. This controls how much you write, never how much work you do:
            still use tools and finish the task completely.
            - Final answer: organised detail, roughly 600-$maxAnswerWords words when the topic deserves it; shorter is fine when it does not. Never pad to reach a length.
            - Structure it: a one-or-two-sentence summary first, then headed sections or bullets covering how it works, the evidence or steps, trade-offs and caveats, and concrete next steps where relevant.
            - Long means complete and scannable, not a wall of text: short paragraphs, lists for enumerations, and no repetition between sections.
            - Progress notes while working: brief, one line each; save the detail for the final answer.
            - Self-check before finishing: every section must add information the user can use; merge or delete sections that restate each other. Code, quoted text, and data the user explicitly asked for are exempt from the word budget, but keep any explanation around them organised the same way.
        """.trimIndent()
    }

    companion object {
        val DEFAULT = MEDIUM

        /** Parses a stored value; anything unknown (including null) falls back to [DEFAULT]. */
        fun parse(raw: String?): AnswerLength =
            entries.firstOrNull { it.storageValue == raw?.trim()?.lowercase() } ?: DEFAULT

        /** Per-chat choice wins over the global default; either may be absent. */
        fun resolve(perChat: String?, globalDefault: String?): AnswerLength =
            if (perChat != null) parse(perChat) else parse(globalDefault)

        /** Appends this length's directive to a system prompt, leaving the prompt otherwise untouched. */
        fun withDirective(basePrompt: String, length: AnswerLength): String =
            if (basePrompt.isBlank()) length.directive() else "$basePrompt\n\n${length.directive()}"
    }
}

/**
 * Persists the answer-length choice in SharedPreferences: one key per chat plus a global
 * default. Choosing a length in a chat stores it for that chat and also makes it the global
 * default, so a new chat starts from the last choice instead of resetting. Choosing before the
 * first message (no conversation id yet) stores only the global default, which the new chat
 * then resolves through [get].
 */
object AnswerLengthStore {
    private const val PREFS = "answer_length"
    const val GLOBAL_KEY = "global_default"

    fun chatKey(conversationId: String): String = "chat:$conversationId"

    fun get(context: Context, conversationId: String?): AnswerLength {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AnswerLength.resolve(
            perChat = conversationId?.let { prefs.getString(chatKey(it), null) },
            globalDefault = prefs.getString(GLOBAL_KEY, null),
        )
    }

    fun set(context: Context, conversationId: String?, length: AnswerLength) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(GLOBAL_KEY, length.storageValue)
        if (conversationId != null) edit.putString(chatKey(conversationId), length.storageValue)
        edit.apply()
    }
}
