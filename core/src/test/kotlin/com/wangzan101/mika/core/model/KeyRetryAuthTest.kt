package com.wangzan101.mika.core.model

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MiniMax (via NVIDIA) intermittently answers HTTP 401 "Invalid unsecured/JWS/JWE header"
 * after one or two successful calls. That is not a dead key, so it must not be recorded as
 * exhausted: retry the same request 1–2 times on the same key with a short backoff, then
 * rotate/fall back, and only then surface the real error.
 */
class KeyRetryAuthTest {
    private fun transientAuth() = ModelError.Auth(
        model = "minimaxai/minimax-m2",
        status = 401,
        detail = """{"type":"about:blank","title":"401 Unauthorized","detail":"Invalid unsecured/JWS/JWE header"}""",
    )

    @Test fun `transient JWS 401 is retried on the same key before rotating`() = runTest {
        var call = 0
        val sent = mutableListOf<String?>()
        val ledger = RecordingLedger()
        val result = withKeyRotationOnFailure(
            nextKey = { "k1" },
            ledger = ledger,
            send = { key ->
                sent += key
                call++
                if (call < 3) throw transientAuth() else "ok"
            },
        )
        assertEquals("ok", result)
        assertEquals(listOf<String?>("k1", "k1", "k1"), sent)
        assertEquals("transient 401 must never exhaust the key", emptyList<String>(), ledger.rejectedKeys)
    }

    @Test fun `invalid key 401 still rotates immediately and records the key`() = runTest {
        val sent = mutableListOf<String?>()
        val ledger = RecordingLedger()
        var call = 0
        val result = withKeyRotationOnFailure(
            nextKey = ArrayDeque(listOf("k1", "k2"))::removeFirstOrNull,
            ledger = ledger,
            send = { key ->
                sent += key
                call++
                if (call == 1) throw ModelError.Auth("m", 401, """{"error":"invalid_api_key"}""") else "ok"
            },
        )
        assertEquals("ok", result)
        assertEquals(listOf<String?>("k1", "k2"), sent)
        assertEquals(listOf("k1"), ledger.rejectedKeys)
    }

    @Test fun `transient 401 gives up after the retry budget and surfaces the real error`() = runTest {
        val ledger = RecordingLedger()
        val failure = runCatching {
            withKeyRotationOnFailure(
                nextKey = { "solo" },
                ledger = ledger,
                send = { throw transientAuth() },
            )
        }.exceptionOrNull()
        assertTrue("expected the real auth error, got $failure", failure is ModelError.Auth)
        assertEquals("a flaky provider must not exhaust the only key", emptyList<String>(), ledger.rejectedKeys)
    }

    @Test fun `after the retry budget a transient 401 falls back to another key without exhausting the flaky one`() = runTest {
        val ledger = RecordingLedger()
        val keys = ArrayDeque(listOf("k1", "k2"))
        var k1Calls = 0
        val result = withKeyRotationOnFailure(
            nextKey = keys::removeFirstOrNull,
            ledger = ledger,
            send = { key ->
                if (key == "k1") {
                    k1Calls++
                    throw transientAuth()
                } else "ok"
            },
        )
        assertEquals("ok", result)
        assertEquals("first try plus two retries on the flaky key", 3, k1Calls)
        assertEquals("the flaky key must stay usable in the pool", emptyList<String>(), ledger.rejectedKeys)
    }

    @Test fun `http path retries a transient 401 on the same key`() = runTest {
        var call = 0
        val keys = mutableListOf<String?>()
        val ledger = RecordingLedger()
        val response = requestWithKeyRotation(
            nextKey = { "k1" },
            ledger = ledger,
            mapError = { status, _, body -> ModelError.Auth("m", status, body) },
        ) { key ->
            keys += key
            call++
            if (call < 3) RawResponse(401, null, """{"detail":"Invalid unsecured/JWS/JWE header"}""")
            else RawResponse(200, null, "{}")
        }
        assertEquals(200, response.status)
        assertEquals(listOf<String?>("k1", "k1", "k1"), keys)
        assertEquals(emptyList<String>(), ledger.rejectedKeys)
    }

    @Test fun `transient 401 marker detection is narrow`() {
        assertTrue(TransientAuthRetry.marked("Invalid unsecured/JWS/JWE header"))
        assertTrue(TransientAuthRetry.marked("{'detail':'invalid unsecured jws/jwe header'}"))
        assertTrue(TransientAuthRetry.marked("JWS/JWE header invalid"))
        assertTrue(!TransientAuthRetry.marked("""{"error":"invalid_api_key"}"""))
        assertTrue(!TransientAuthRetry.marked("API key not valid"))
        assertTrue(!TransientAuthRetry.marked("incorrect key"))
        assertTrue(!TransientAuthRetry.marked(""))
        assertTrue(!TransientAuthRetry.marked(null))
    }

    @Test fun `keyRejectionOf exposes the transient flag only for the flaky marker`() {
        assertEquals(true, keyRejectionOf(transientAuth())?.transientAuth)
        assertEquals(false, keyRejectionOf(ModelError.Auth("m", 401, "invalid_api_key"))?.transientAuth)
        assertEquals(false, keyRejectionOf(ModelError.RateLimited(1000L))?.transientAuth)
    }

    private class RecordingLedger : KeyLedger {
        val rejectedKeys = mutableListOf<String>()
        override fun rejected(key: String, retryAfterMs: Long?, status: Int) { rejectedKeys += key }
    }
}
