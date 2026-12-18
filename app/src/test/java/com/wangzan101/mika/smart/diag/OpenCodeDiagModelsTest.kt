package com.wangzan101.mika.smart.diag

import com.wangzan101.mika.smart.runtime.OpenCodeSizes
import com.wangzan101.mika.smart.runtime.OpenCodeVerifyResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * WP2 honesty + report tests:
 * - the "Preview — engine not installed yet" label exists and is shown while the engine is absent;
 * - provider auth/limit failures are classified apart from engine failures;
 * - the gate report never carries a secret value.
 */
class OpenCodeDiagModelsTest {
    private val stringsFile = File("src/main/res/values/strings_chat.xml")

    private fun stringsText(): String {
        assertTrue("strings_chat.xml missing: ${stringsFile.absolutePath}", stringsFile.isFile)
        return stringsFile.readText()
    }

    @Test fun previewLabelExistsAndIsUsedWhileEngineIsAbsent() {
        val text = stringsText()
        assertTrue(
            "preview label string missing",
            text.contains("name=\"opencode_diag_preview_label\"") && text.contains("Preview — engine not installed yet"),
        )
        assertTrue("smart mode note must say preview", text.contains("name=\"smart_mode_note\"") && text.contains("Preview — engine not installed yet"))
        assertTrue("smart pill must say preview", text.contains("name=\"smart_mode_pill_on\"") && text.contains("Smart preview"))
        assertTrue("opencode models footer must say preview", text.contains("name=\"opencode_models_footer\"") && text.contains("Preview — engine not installed yet"))

        // Engine absent / unverified -> the honesty label is required.
        assertTrue(openCodePreviewLabelNeeded(null))
        assertTrue(openCodePreviewLabelNeeded(OpenCodeVerifyResult(ok = false, reason = "missing")))
        // Verified engine -> no preview label.
        assertFalse(openCodePreviewLabelNeeded(OpenCodeVerifyResult(ok = true, binaryExists = true)))
    }

    @Test fun providerAuthAndLimitFailuresAreNotEngineFailures() {
        assertEquals(PromptFailureKind.AUTH_OR_LIMIT, classifyPromptFailure("login required", null))
        assertEquals(PromptFailureKind.AUTH_OR_LIMIT, classifyPromptFailure("401 Unauthorized", null))
        assertEquals(PromptFailureKind.AUTH_OR_LIMIT, classifyPromptFailure("rate limit exceeded", null))
        assertEquals(PromptFailureKind.AUTH_OR_LIMIT, classifyPromptFailure("free limit reached", "{\"reason\":\"quota\"}"))
        assertEquals(PromptFailureKind.AUTH_OR_LIMIT, classifyPromptFailure("invalid api key", null))
        assertEquals(PromptFailureKind.ENGINE, classifyPromptFailure("session/prompt ended with stopReason=error", null))
        assertEquals(PromptFailureKind.ENGINE, classifyPromptFailure("process closed its stdout (exit code 137)", null))
        assertEquals(PromptFailureKind.ENGINE, classifyPromptFailure(null, null))
    }

    @Test fun gateReportMarksMissingMeasurementsAndNeverLeaksTheSecret() {
        val secret = "nusa-fake-secret-DO-NOT-LEAK-98765"
        val data = OpenCodeGateReportData(
            generatedAtMs = 1_700_000_000_000L,
            appVersion = "1.0.8",
            gitHash = "deadbee",
            device = DeviceDiagInfo("Samsung", "SM-S918B", "14", 34, "arm64-v8a"),
            runtimeChecked = true,
            verify = OpenCodeVerifyResult(ok = false, reason = "runtime binary is missing"),
            runtimeState = null,
            sizesBaseline = OpenCodeSizes(),
            sizesAfterInstall = null,
            sizesAfterAcpStart = null,
            sizesCurrent = OpenCodeSizes(),
            lastInstall = null,
            lastRemoval = null,
            version = null,
            handshake = null,
            rssAfterStartKb = null,
            rssAfterStartProbe = null,
            session = null,
            idle = null,
            freePrompt = PromptDiagResult(
                gate = "B1", title = "Free model", model = "opencode/big-pickle", ok = false,
                stopReason = null, elapsedMs = 1200, firstUpdateMs = null, updateCount = 0,
                text = "key $secret rejected", errorText = "login required", failureKind = PromptFailureKind.AUTH_OR_LIMIT,
                permissionRequestsCancelled = 0, malformedLines = 0, sessionId = "s1",
                rssProbeAvailable = false, rssMaxKb = null, rssLastKb = null,
            ),
            ownPrompt = null,
            stop = null,
            providerConfigured = true,
            providerBaseUrl = "https://api.example.test/v1",
            providerModelId = "my-model",
        )
        val report = OpenCodeGateReport.render(data) { it.replace(secret, "[redacted]") }
        assertFalse("secret leaked into the gate report", report.contains(secret))
        assertTrue(report.contains("[redacted]"))
        assertTrue(report.contains("NOT RUN"))
        assertTrue(report.contains("missing:"))
        assertTrue(report.contains("provider proof failed"))
        assertTrue(report.contains("API key: [present, stored encrypted; value never shown]"))
        assertTrue(report.contains("INCOMPLETE — missing:"))
        assertTrue(report.contains("Gate A automatic completeness:"))
    }
}
