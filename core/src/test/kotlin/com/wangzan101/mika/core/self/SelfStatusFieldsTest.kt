package com.wangzan101.mika.core.self

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Self-power A: `mika_status` answers identity and device facts from tools, never from memory.
 * A field that is unknown is left out instead of being guessed or dumped as null.
 */
class SelfStatusFieldsTest {
    private fun jsonOf(status: SelfStatus): JsonObject = status.toJson().jsonObject

    @Test fun identityFieldsLandUnderApp() {
        val j = jsonOf(SelfStatus(appVersion = "1.0.13", appBuild = "deadbee", beta = false, sdk = 35,
            packageName = "com.wangzan101.mika.dev", androidRelease = "15", deviceModel = "SM-G998N"))
        val app = j["app"]!!.jsonObject
        assertEquals("1.0.13", app["version"]!!.jsonPrimitive.content)
        assertEquals("deadbee", app["build"]!!.jsonPrimitive.content)
        assertEquals("com.wangzan101.mika.dev", app["package"]!!.jsonPrimitive.content)
        assertEquals("15", app["androidRelease"]!!.jsonPrimitive.content)
        assertEquals("SM-G998N", app["deviceModel"]!!.jsonPrimitive.content)
    }

    @Test fun identityFieldsAreOmittedWhenEmpty() {
        val j = jsonOf(SelfStatus(appVersion = "1"))
        val app = j["app"]!!.jsonObject
        assertNull("empty package must not be written", app["package"])
        assertNull("empty release must not be written", app["androidRelease"])
        assertNull("empty model must not be written", app["deviceModel"])
    }

    @Test fun deviceFactsLandUnderDevice() {
        val j = jsonOf(SelfStatus(storageFreeBytes = 1024, ramAvailableBytes = 2048))
        val dev = j["device"]!!.jsonObject
        assertEquals(1024L, dev["storageFreeBytes"]!!.jsonPrimitive.long)
        assertEquals(2048L, dev["ramAvailableBytes"]!!.jsonPrimitive.long)
    }

    @Test fun deviceFactsOmittedWhenUnknown() {
        val j = jsonOf(SelfStatus())
        assertNull("no device object when nothing is known", j["device"])
    }

    @Test fun statusCarriesNoSecretBearingKeys() {
        val j = jsonOf(SelfStatus(appVersion = "1", packageName = "com.wangzan101.mika.dev")).toString()
        for (key in listOf("apiKey", "apikey", "token", "secret", "password", "credential")) {
            assertFalse("status must never carry $key", j.contains("\"$key\"", ignoreCase = true))
        }
    }

    @Test fun nullsNeverDump() {
        val j = jsonOf(SelfStatus(appVersion = "1")).toString()
        assertFalse("no null dumps", j.contains("null"))
    }
}
