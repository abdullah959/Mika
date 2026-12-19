package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.model.wholeEnd
import com.wangzan101.mika.core.net.scalar
import com.wangzan101.mika.core.screen.observation.Untrusted
import com.wangzan101.mika.core.search.WebFetch
import com.wangzan101.mika.core.search.WebFetchResult
import com.wangzan101.mika.core.search.WebSearch
import com.wangzan101.mika.core.search.WebSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Direct read-only tools for the chat itself, so a quick lookup does not need a dispatched task:
 * web search, reading one page as text, and searching saved memory. All three only read, so the
 * model may call several in one reply when the lookups are independent; how many, and whether to
 * batch at all, is the model's call. Anything that changes something, operates the phone, or
 * needs many steps still goes through dispatch_task. A missing port answers plainly instead of
 * pretending, so the model can fall back to dispatching.
 */
class DeskReads(
    private val webSearch: WebSearch? = null,
    private val webFetch: WebFetch? = null,
    private val memory: (suspend (String) -> String?)? = null,
    /** Installed apps as (package, label) pairs; null when unavailable here. */
    private val installedApps: (suspend () -> List<Pair<String, String>>)? = null,
    /** Own status as a JSON object; null when unavailable here. */
    private val status: (suspend () -> JsonObject)? = null,
    /** Live phone state (battery, network, RAM, storage) as a JSON object; null when unavailable here. */
    private val systemInfo: (suspend () -> JsonObject)? = null,
) {
    suspend fun execute(name: String, args: JsonObject): JsonObject = try {
        when (name) {
            DeskTools.WEB_SEARCH -> search(args)
            DeskTools.WEB_FETCH -> fetch(args)
            DeskTools.MEMORY_SEARCH -> memorySearch(args)
            DeskTools.PHONE_LIST_APPS -> listApps(args)
            DeskTools.MIKA_STATUS -> ownStatus()
            DeskTools.SYSTEM_INFO -> ownSystemInfo()
            else -> buildJsonObject { put("status", "unsupported") }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        buildJsonObject {
            put("ok", false)
            put("error", "read_failed")
            put("message", e.message ?: e::class.simpleName ?: "read failed")
        }
    }

    private suspend fun search(args: JsonObject): JsonObject {
        val query = args.scalar("query")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return failure("missing_query", "Give the words to search for.")
        val service = webSearch ?: return failure(
            "web_search_not_configured",
            "Web search is not set up here. Start the lookup with dispatch_task instead.",
        )
        val count = (args.scalar("count")?.trim()?.toIntOrNull() ?: 5).coerceIn(1, WebSearch.MAX_COUNT)
        return when (val result = service.search(query.take(500), count)) {
            is WebSearchResult.Success -> buildJsonObject {
                put("ok", true)
                put("results", JsonArray(result.hits.map { hit ->
                    buildJsonObject {
                        put("title", Untrusted.wrap(hit.title))
                        put("url", Untrusted.wrap(hit.url))
                        put("snippet", Untrusted.wrap(hit.snippet))
                    }
                }))
                if (result.hits.isEmpty()) put("hint", "No results. Try a different query.")
            }
            is WebSearchResult.Failure -> buildJsonObject {
                put("ok", false)
                put("error", result.code)
                put("message", result.message)
                result.retryAfterSeconds?.let { put("retryAfterSeconds", it) }
            }
        }
    }

    private suspend fun fetch(args: JsonObject): JsonObject {
        val raw = args.scalar("url")?.trim().orEmpty()
        val target = WebFetch.parseUrl(raw) ?: return failure("invalid_url", "Enter an HTTP or HTTPS address.")
        val service = webFetch ?: return failure(
            "web_fetch_unavailable",
            "Reading a page directly is not available here. Start it with dispatch_task instead.",
        )
        val offset = (args.scalar("offset")?.trim()?.toIntOrNull() ?: 0).coerceAtLeast(0)
        return when (val result = service.fetch(target.toString())) {
            is WebFetchResult.Success -> {
                val page = result.page
                val from = offset.coerceAtMost(page.text.length)
                val end = page.text.wholeEnd(from, MAX_FETCH_CHARS)
                buildJsonObject {
                    put("ok", true)
                    put("url", page.url)
                    if (page.finalUrl.isNotBlank() && page.finalUrl != page.url) put("finalUrl", page.finalUrl)
                    if (page.title.isNotBlank()) put("title", Untrusted.wrap(page.title))
                    put("text", Untrusted.wrap(page.text.substring(from, end)))
                    put("chars", page.text.length)
                    if (from > 0) put("offset", from)
                    if (end < page.text.length) {
                        put("truncated", true)
                        put("nextOffset", end)
                        put("hint", "Call web_fetch again with offset=$end to read on.")
                    }
                    if (page.cut) put("pageCut", true)
                }
            }
            is WebFetchResult.Failure -> buildJsonObject {
                put("ok", false)
                put("error", result.code)
                put("message", result.message)
                result.retryAfterSeconds?.let { put("retryAfterSeconds", it) }
            }
        }
    }

    private suspend fun memorySearch(args: JsonObject): JsonObject {
        val query = args.scalar("query")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return failure("missing_query", "Give the words to search memory for.")
        val recall = memory ?: return failure("memory_unavailable", "Saved memory is not available here.")
        val found = recall(query.take(500))
        return buildJsonObject {
            put("ok", true)
            put("found", found != null)
            if (found != null) put("memories", found)
        }
    }

    private suspend fun listApps(args: JsonObject): JsonObject {
        val port = installedApps ?: return failure(
            "phone_list_apps_unavailable",
            "Listing installed apps directly is not available here. Start it with dispatch_task instead.",
        )
        val query = args.scalar("query")?.trim()?.lowercase().orEmpty()
        val all = port()
        val matched = if (query.isEmpty()) all else all.filter {
            query in it.first.lowercase() || query in it.second.lowercase()
        }
        if (args["count_only"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } == "true") {
            return buildJsonObject { put("ok", true); put("count", matched.size) }
        }
        val shown = matched.take(MAX_APPS)
        return buildJsonObject {
            put("ok", true)
            put("count", matched.size)
            put("apps", JsonArray(shown.map { (pkg, label) ->
                buildJsonObject { put("package", pkg); put("label", Untrusted.wrap(label)) }
            }))
            if (matched.size > shown.size) put("hint", "Showing ${shown.size} of ${matched.size}; call again with a query to narrow.")
        }
    }

    private suspend fun ownStatus(): JsonObject {
        val port = status ?: return failure(
            "mika_status_unavailable",
            "Reading own status directly is not available here. Start it with dispatch_task instead.",
        )
        return buildJsonObject { put("ok", true); put("status", port()) }
    }

    private suspend fun ownSystemInfo(): JsonObject {
        val port = systemInfo ?: return failure(
            "system_info_unavailable",
            "Reading phone system state directly is not available here. Start it with dispatch_task instead.",
        )
        return buildJsonObject { put("ok", true); put("system", port()) }
    }

    private fun failure(code: String, message: String) = buildJsonObject {
        put("ok", false)
        put("error", code)
        put("message", message)
    }

    companion object {
        /** One page read returns at most this much text; offset reads on. */
        const val MAX_FETCH_CHARS = 12_000
        /** One app list returns at most this many entries; query narrows. */
        const val MAX_APPS = 300
    }
}
