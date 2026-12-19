package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.search.WebFetch
import com.wangzan101.mika.core.search.WebFetchResult
import com.wangzan101.mika.core.search.WebPage
import com.wangzan101.mika.core.search.WebSearch
import com.wangzan101.mika.core.search.WebSearchHit
import com.wangzan101.mika.core.search.WebSearchResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskReadsTest {
    private fun args(vararg pairs: Pair<String, String>): JsonObject =
        buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }

    @Test fun webSearchReturnsHitsDirectly() = runBlocking {
        val reads = DeskReads(webSearch = object : WebSearch {
            override suspend fun search(query: String, count: Int) =
                WebSearchResult.Success(listOf(WebSearchHit("Title", "https://example.com", "Snippet")))
        })
        val out = reads.execute(DeskTools.WEB_SEARCH, args("query" to "nusa"))
        assertEquals(true, out["ok"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(1, out["results"]!!.jsonArray.size)
    }

    @Test fun webFetchReadsPageAndPagesOn() = runBlocking {
        val reads = DeskReads(webFetch = object : WebFetch {
            override suspend fun fetch(url: String) =
                WebFetchResult.Success(WebPage(url, url, "Page", "x".repeat(20_000)))
        })
        val out = reads.execute(DeskTools.WEB_FETCH, args("url" to "https://example.com"))
        assertEquals(true, out["ok"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(DeskReads.MAX_FETCH_CHARS.toString(), out["nextOffset"]!!.jsonPrimitive.content)
    }

    @Test fun memorySearchReturnsSavedMemory() = runBlocking {
        val reads = DeskReads(memory = { q -> if (q == "wife") "- wife is called nusai" else null })
        val out = reads.execute(DeskTools.MEMORY_SEARCH, args("query" to "wife"))
        assertTrue(out["memories"]!!.jsonPrimitive.content.contains("nusai"))
        val none = reads.execute(DeskTools.MEMORY_SEARCH, args("query" to "other"))
        assertEquals("false", none["found"]!!.jsonPrimitive.content)
    }

    @Test fun missingPortsSaySoPlainly() = runBlocking {
        val reads = DeskReads()
        val search = reads.execute(DeskTools.WEB_SEARCH, args("query" to "x"))
        assertEquals("web_search_not_configured", search["error"]!!.jsonPrimitive.content)
        val fetch = reads.execute(DeskTools.WEB_FETCH, args("url" to "not a url"))
        assertEquals("invalid_url", fetch["error"]!!.jsonPrimitive.content)
    }

    @Test fun phoneListAppsAndStatusReadDirectly() = runBlocking {
        val reads = DeskReads(
            installedApps = { listOf("com.example.alpha" to "Alpha", "com.example.beta" to "Beta") },
            status = { buildJsonObject { put("accessibility", "on") } },
            systemInfo = { buildJsonObject { put("batteryPercent", 78) } },
        )
        val all = reads.execute(DeskTools.PHONE_LIST_APPS, args())
        assertEquals("2", all["count"]!!.jsonPrimitive.content)
        val filtered = reads.execute(DeskTools.PHONE_LIST_APPS, args("query" to "beta"))
        assertEquals("1", filtered["count"]!!.jsonPrimitive.content)
        val countOnly = reads.execute(DeskTools.PHONE_LIST_APPS, args("count_only" to "true"))
        assertEquals("2", countOnly["count"]!!.jsonPrimitive.content)
        assertEquals(null, countOnly["apps"])
        val status = reads.execute(DeskTools.MIKA_STATUS, args())
        assertEquals("on", status["status"]!!.jsonObject["accessibility"]!!.jsonPrimitive.content)
        val system = reads.execute(DeskTools.SYSTEM_INFO, args())
        assertEquals("78", system["system"]!!.jsonObject["batteryPercent"]!!.jsonPrimitive.content)
        val noSystem = DeskReads().execute(DeskTools.SYSTEM_INFO, args())
        assertEquals("system_info_unavailable", noSystem["error"]!!.jsonPrimitive.content)
        val missing = DeskReads().execute(DeskTools.PHONE_LIST_APPS, args())
        assertEquals("phone_list_apps_unavailable", missing["error"]!!.jsonPrimitive.content)
    }

    @Test fun userToolSetIncludesDirectReads() {
        val names = DeskTools.specs(DeskToolSet.User).map { it["name"]!!.jsonPrimitive.content }
        assertTrue(DeskTools.WEB_SEARCH in names)
        assertTrue(DeskTools.WEB_FETCH in names)
        assertTrue(DeskTools.MEMORY_SEARCH in names)
        assertTrue(DeskTools.PHONE_LIST_APPS in names)
        assertTrue(DeskTools.MIKA_STATUS in names)
        assertTrue(DeskTools.SYSTEM_INFO in names)
        assertTrue(DeskTools.DISPATCH in names)
    }
}
