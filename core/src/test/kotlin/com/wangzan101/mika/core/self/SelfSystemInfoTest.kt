package com.wangzan101.mika.core.self

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** `system_info`: live phone state goes out as plain facts, unknown stays out, no secrets ride along. */
class SelfSystemInfoTest {
    private fun jsonOf(info: SelfSystemInfo): JsonObject = info.toJson()

    @Test fun liveFactsSerializePlainly() {
        val j = jsonOf(
            SelfSystemInfo(
                batteryPercent = 78, charging = true, powerSave = false, screenOn = true,
                network = "wifi", metered = false, uptimeMs = 123_456L,
                ramTotalBytes = 8_000L, ramAvailableBytes = 3_000L,
                storageTotalBytes = 64_000L, storageFreeBytes = 12_000L,
            ),
        )
        assertEquals("78", j["batteryPercent"]!!.jsonPrimitive.content)
        assertEquals("true", j["charging"]!!.jsonPrimitive.content)
        assertEquals("false", j["powerSave"]!!.jsonPrimitive.content)
        assertEquals("true", j["screenOn"]!!.jsonPrimitive.content)
        assertEquals("wifi", j["network"]!!.jsonPrimitive.content)
        assertEquals("false", j["metered"]!!.jsonPrimitive.content)
        assertEquals(123_456L, j["uptimeMs"]!!.jsonPrimitive.long)
        assertEquals(8_000L, j["ramTotalBytes"]!!.jsonPrimitive.long)
        assertEquals(3_000L, j["ramAvailableBytes"]!!.jsonPrimitive.long)
        assertEquals(64_000L, j["storageTotalBytes"]!!.jsonPrimitive.long)
        assertEquals(12_000L, j["storageFreeBytes"]!!.jsonPrimitive.long)
    }

    @Test fun unknownFieldsAreLeftOut() {
        val j = jsonOf(SelfSystemInfo(batteryPercent = 50))
        assertEquals(setOf("batteryPercent"), j.keys)
        assertTrue(jsonOf(SelfSystemInfo()).isEmpty())
    }

    @Test fun badValuesAreNotWritten() {
        val j = jsonOf(
            SelfSystemInfo(
                batteryPercent = 250, network = "carrier-secret-name", uptimeMs = -5L,
                ramTotalBytes = 0L, ramAvailableBytes = -1L, storageTotalBytes = 0L, storageFreeBytes = -1L,
            ),
        )
        assertEquals("100", j["batteryPercent"]!!.jsonPrimitive.content)
        assertNull("unknown network labels must not leak through", j["network"])
        assertNull(j["uptimeMs"])
        assertNull(j["ramTotalBytes"])
        assertNull(j["ramAvailableBytes"])
        assertNull(j["storageTotalBytes"])
        assertNull(j["storageFreeBytes"])
    }

    @Test fun noSecretBearingKeys() {
        val j = jsonOf(SelfSystemInfo(batteryPercent = 78)).toString()
        for (key in listOf("apiKey", "token", "secret", "password", "imei", "serial", "phoneNumber")) {
            assertFalse("system_info must never carry $key", j.contains("\"$key\"", ignoreCase = true))
        }
    }
}
