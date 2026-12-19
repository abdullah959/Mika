package com.wangzan101.mika.smart.diag

import com.wangzan101.mika.smart.OpenCodeFreeModels
import com.wangzan101.mika.smart.runtime.OpenCodeInstallOutcome
import com.wangzan101.mika.smart.runtime.OpenCodeInstallProgress
import com.wangzan101.mika.smart.runtime.OpenCodeRemoval
import com.wangzan101.mika.smart.runtime.OpenCodeRuntimeState
import com.wangzan101.mika.smart.runtime.OpenCodeSizes
import com.wangzan101.mika.smart.runtime.OpenCodeVerifyResult
import com.wangzan101.mika.smart.runtime.formatBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What the error card's Retry button should run again. */
enum class DiagRetry { INSTALL, VERSION, INITIALIZE, SESSION, PROMPT_FREE, PROMPT_OWN, STOP, IDLE }

data class DiagError(
    val title: String,
    val message: String,
    val retry: DiagRetry? = null,
)

enum class PromptFailureKind { NONE, AUTH_OR_LIMIT, ENGINE }

data class VersionTestResult(
    val command: String,
    val exitCode: Int?,
    val elapsedMs: Long,
    val stdout: String,
    val stderrTail: String,
    val timedOut: Boolean,
) {
    val ok: Boolean get() = !timedOut && exitCode == 0
}

/**
 * Prototype Gate evidence: `ls -1 /proc` from inside the OpenCode jail. Today the jail binds full
 * host `/proc` (prototype only), so this records what is actually visible. It becomes the
 * "NOT RUN" / small allowlist evidence once the synthetic-proc release blocker is fixed.
 */
data class JailProcDiag(
    val command: String,
    val exitCode: Int?,
    val elapsedMs: Long,
    val output: String,
    val stderrTail: String,
    val timedOut: Boolean,
) {
    val ok: Boolean get() = !timedOut && exitCode == 0
}

data class AcpAuthMethod(
    val id: String,
    val name: String,
    val description: String?,
)

data class AcpHandshakeResult(
    val protocolVersion: Int?,
    val agentName: String?,
    val agentVersion: String?,
    val capabilitiesJson: String,
    val authMethods: List<AcpAuthMethod>,
    val rawResult: String,
    val elapsedMs: Long,
    val malformedLines: Int,
    val stderrTail: String,
    val rssKb: Long?,
    val probeText: String,
) {
    val withinTarget: Boolean get() = elapsedMs < HANDSHAKE_TARGET_MS

    companion object {
        const val HANDSHAKE_TARGET_MS = 5_000L
    }
}

data class AcpSessionDiag(
    val sessionId: String?,
    val elapsedMs: Long,
    val configOptions: List<AcpConfigOption>,
    val modelOptionValues: List<String>,
    val catalogPresent: List<String>,
    val catalogAbsent: List<String>,
    val modesCurrent: String?,
    val modesAvailable: List<Pair<String, String>>,
    val rawResult: String,
    val malformedLines: Int,
) {
    val modelOption: AcpConfigOption? get() = configOptions.firstOrNull { it.id == "model" }
    val modeOption: AcpConfigOption? get() = configOptions.firstOrNull { it.id == "mode" }
}

/** One Gate B1 attempt against one free model, in rotation order. */
data class PromptAttemptDiag(
    val model: String,
    val ok: Boolean,
    val elapsedMs: Long,
    val text: String,
    val errorText: String?,
    val failureKind: PromptFailureKind,
)

data class PromptDiagResult(
    /** "B1" for the free model, "B2" for the custom provider. */
    val gate: String,
    val title: String,
    val model: String,
    val ok: Boolean,
    val stopReason: String?,
    val elapsedMs: Long,
    val firstUpdateMs: Long?,
    val updateCount: Int,
    val text: String,
    val errorText: String?,
    val failureKind: PromptFailureKind,
    val permissionRequestsCancelled: Int,
    val malformedLines: Int,
    val sessionId: String?,
    val rssProbeAvailable: Boolean,
    val rssMaxKb: Long?,
    val rssLastKb: Long?,
    /** Gate B1 only: every free model tried, in order. Empty for B2 / single-model runs. */
    val attempts: List<PromptAttemptDiag> = emptyList(),
    /** Gate B1 only: candidates the fresh session/new no longer served (never attempted). */
    val skippedModels: List<String> = emptyList(),
    /**
     * The live model list this run's session/new returned, used as a guard right before an
     * attempt is counted (a candidate not in this list is skipped, never blamed on the provider).
     */
    val liveModels: List<String> = emptyList(),
    val processFailed: Boolean = false,
) {
    val statusLabel: String
        get() = when {
            ok -> "PROMPT OK"
            failureKind == PromptFailureKind.AUTH_OR_LIMIT -> "PROVIDER PROOF FAILED (auth/login/limit — engine proof unaffected)"
            else -> "FAILED"
        }
}

data class IdleDiag(
    val elapsedMs: Long,
    val samples: Int,
    val probeAvailable: Boolean,
    val rssAfterKb: Long?,
    val rssMaxKb: Long?,
    val probeText: String,
) {
    companion object {
        const val REQUIRED_MS = 60_000L
    }
}

data class StopDiag(
    val hadProcess: Boolean,
    val exitCode: Int?,
    val graceful: Boolean,
    val forced: Boolean,
    val stopElapsedMs: Long,
    val probeAvailable: Boolean,
    val leftoverCount: Int?,
    val clean: Boolean?,
    val probeText: String,
) {
    val cleanLabel: String
        get() = when (clean) {
            true -> "NONE"
            false -> "$leftoverCount leftover process(es)"
            null -> "UNKNOWN (process scan unavailable: $probeText)"
        }
}

data class DeviceDiagInfo(
    val manufacturer: String,
    val model: String,
    val release: String,
    val sdk: Int,
    val abi: String,
)

/** Device/action state rendered by the diagnostic screen. */
data class OpenCodeDiagState(
    val runtimeChecked: Boolean = false,
    val runtime: OpenCodeVerifyResult? = null,
    val runtimeState: OpenCodeRuntimeState? = null,
    val sizes: OpenCodeSizes? = null,
    val sizesBaseline: OpenCodeSizes? = null,
    val sizesAfterInstall: OpenCodeSizes? = null,
    val sizesAfterAcpStart: OpenCodeSizes? = null,
    val lastInstall: OpenCodeInstallOutcome? = null,
    val lastRemoval: OpenCodeRemoval? = null,
    val installing: Boolean = false,
    val installProgress: OpenCodeInstallProgress? = null,
    val busy: Boolean = false,
    val busyLabel: String? = null,
    val error: DiagError? = null,
    val versionResult: VersionTestResult? = null,
    val procListing: JailProcDiag? = null,
    val handshake: AcpHandshakeResult? = null,
    val rssAfterStartKb: Long? = null,
    val rssAfterStartProbe: String? = null,
    val session: AcpSessionDiag? = null,
    val idle: IdleDiag? = null,
    val idleProgressSec: Int? = null,
    val freePrompt: PromptDiagResult? = null,
    val ownPrompt: PromptDiagResult? = null,
    val stop: StopDiag? = null,
    val engineAlive: Boolean = false,
    val engineModel: String? = null,
    val provider: com.wangzan101.mika.smart.runtime.OpenCodeCustomProviderConfig? = null,
    val providerNotice: String? = null,
    val report: String? = null,
)

/**
 * Honesty rule: while the engine is missing or unverified, every surface that could look like a
 * working OpenCode must show the "Preview — engine not installed yet" label instead.
 */
fun openCodePreviewLabelNeeded(runtime: OpenCodeVerifyResult?): Boolean = runtime?.ok != true

data class OpenCodeGateReportData(
    val generatedAtMs: Long,
    val appVersion: String,
    val gitHash: String,
    val device: DeviceDiagInfo,
    val runtimeChecked: Boolean,
    val verify: OpenCodeVerifyResult?,
    val runtimeState: OpenCodeRuntimeState?,
    val sizesBaseline: OpenCodeSizes?,
    val sizesAfterInstall: OpenCodeSizes?,
    val sizesAfterAcpStart: OpenCodeSizes?,
    val sizesCurrent: OpenCodeSizes?,
    val lastInstall: OpenCodeInstallOutcome?,
    val lastRemoval: OpenCodeRemoval?,
    val version: VersionTestResult?,
    val handshake: AcpHandshakeResult?,
    val rssAfterStartKb: Long?,
    val rssAfterStartProbe: String?,
    val session: AcpSessionDiag?,
    val idle: IdleDiag?,
    val freePrompt: PromptDiagResult?,
    val ownPrompt: PromptDiagResult?,
    val stop: StopDiag?,
    val providerConfigured: Boolean,
    val providerBaseUrl: String?,
    val providerModelId: String?,
    val providerContextTokens: Int? = null,
    val providerOutputTokens: Int? = null,
    val procListing: JailProcDiag? = null,
)

/**
 * Classifies an ACP/provider error. Auth/login/rate-limit/quota failures mean the provider
 * proof failed (Gate B); the engine handshake proof (Gate A) is independent.
 */
fun classifyPromptFailure(errorMessage: String?, dataJson: String?): PromptFailureKind {
    val text = (errorMessage.orEmpty() + " " + dataJson.orEmpty()).lowercase(Locale.US)
    if (text.isBlank()) return PromptFailureKind.ENGINE
    return if (ProviderFailurePattern.containsMatchIn(text)) PromptFailureKind.AUTH_OR_LIMIT else PromptFailureKind.ENGINE
}

/**
 * Gate B1 rotation order, built ONLY from the live `session/new` model configOptions values —
 * never from the hardcoded catalog, which can go stale when OpenCode's free list changes.
 * Preferred strong models first, then every remaining live opencode free-suffix model in the order
 * OpenCode listed it. `opencode/big-pickle` is skipped: it is the model whose free limit
 * blocked B1 on device, and it does not carry the `-free` suffix.
 */
fun freeModelRotationOrder(liveModelValues: List<String>): List<String> {
    val live = liveModelValues.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val preferred = listOf(
        "opencode/muse-ember-1.1-free",
        "opencode/deepseek-v4.1-flash-free",
        "opencode/flint-v1.1-free",
    ).filter { it in live }
    val rest = live.filter { it.startsWith("opencode/") && it.endsWith("-free") && it !in preferred }
    return preferred + rest
}

/** B1 passes only on a real text reply; rotation continues past auth/limit and empty replies. */
fun promptAttemptPassed(ok: Boolean, text: String): Boolean = ok && text.isNotBlank()

fun shouldRotateFreeModel(result: PromptDiagResult): Boolean =
    !promptAttemptPassed(result.ok, result.text) &&
        (result.failureKind == PromptFailureKind.AUTH_OR_LIMIT || result.ok)

private val ProviderFailurePattern = Regex(
    "(auth(entication|orization)?|unauthori[sz]ed|forbidden|login|log in|sign in|api[ _-]?key|invalid key|" +
        "401|402|403|429|rate[ _-]?limit|too many requests|quota|usage limit|free[ _-]?limit|provider\\.free-limit|credits?|billing|payment|subscription|insufficient balance)",
    RegexOption.IGNORE_CASE,
)

/** Plain-text gate report. Everything shown here has already been measured; missing items say NOT RUN / UNKNOWN. */
object OpenCodeGateReport {
    fun render(data: OpenCodeGateReportData, redact: (String) -> String = { it }): String {
        val out = StringBuilder()
        fun line(s: String = "") { out.append(s).append('\n') }
        fun section(title: String) {
            line()
            line("== $title ==")
        }
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(data.generatedAtMs))
        val d = data.device
        line("NUSA OPENCODE PROTOTYPE — GATE REPORT")
        line("Generated: $time")
        line("App: ${data.appVersion} (${data.gitHash}) · Device: ${d.manufacturer} ${d.model} · Android ${d.release} (SDK ${d.sdk}) · ABI ${d.abi}")

        section("RUNTIME (WP1)")
        line("Lock: OpenCode v${com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock.VERSION} · archive ${formatBytes(com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock.ARCHIVE_BYTES)} (${com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock.ARCHIVE_BYTES} bytes) · binary ${formatBytes(com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock.UNPACKED_BINARY_BYTES)} (${com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock.UNPACKED_BINARY_BYTES} bytes)")
        line("Archive SHA-256: ${com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock.SHA256}")
        line("Binary SHA-256:  ${com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock.BINARY_SHA256}")
        line("ELF interpreter: ${com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock.ELF_INTERPRETER} (musl AArch64)")
        if (!data.runtimeChecked || data.verify == null) {
            line("Verify: NOT CHECKED YET")
        } else {
            line("Verify: ${data.verify.describe()}")
            data.verify.reason?.takeIf { !data.verify.ok }?.let { line("Reason: $it") }
        }
        data.runtimeState?.let { s ->
            line("State: installedVersion=${s.installedVersion ?: "none"} installedAt=${s.installedAtMs ?: "-"} previousVersion=${s.previousVersion ?: "-"} lastError=${s.lastError ?: "-"}")
        }
        line("Sizes baseline:   ${renderSizes(data.sizesBaseline)}")
        line("Sizes after install: ${renderSizes(data.sizesAfterInstall)}")
        line("Sizes after ACP start: ${renderSizes(data.sizesAfterAcpStart)}")
        line("Sizes current:    ${renderSizes(data.sizesCurrent)}")
        data.lastInstall?.let { i ->
            line("Last install: alreadyInstalled=${i.alreadyInstalled} archive=${formatBytes(i.archiveBytes)} extracted=${formatBytes(i.extractedBytes)} runtimeDir=${formatBytes(i.runtimeBytes)} verified=${i.verification.ok}")
        }
        data.lastRemoval?.let { r ->
            line("Last removal: keptData=${r.keptData} before=[${renderSizes(r.before)}] after=[${renderSizes(r.after)}]")
        }

        section("PROTOTYPE-ONLY RELEASE BLOCKER — FULL HOST /proc")
        line("TODO before Smart release or merge to main: replace the full host /proc bind with a minimal synthetic /proc allowlist containing only what Bun/OpenCode demonstrably needs (no other-PID visibility, no host /proc/<pid> enumeration, read-only).")
        line("Current prototype state: full host /proc is bound into the OpenCode jail for the prototype Gate test only. Tracked in docs/design/plans/2026-12-18-opencode-smart-mode.md.")
        val proc = data.procListing
        if (proc == null) {
            line("Jail ls /proc evidence: NOT RUN")
        } else {
            line("Jail ls /proc evidence: ${if (proc.ok) "OK" else "FAILED"} · exit=${proc.exitCode ?: "none"} timedOut=${proc.timedOut} elapsed=${proc.elapsedMs} ms · cmd=${proc.command}")
            val entries = proc.output.trim().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            line("  visible entries (redacted, bounded): ${entries.ifEmpty { "(empty)" }}")
            if (proc.stderrTail.isNotBlank()) line("  stderr tail: ${proc.stderrTail.trim().takeLast(1200)}")
        }

        section("GATE A — ENGINE MEASUREMENTS")
        val v = data.version
        if (v == null) {
            line("opencode --version: NOT RUN")
        } else {
            line("opencode --version: ${if (v.ok) "OK" else "FAILED"} · exit=${v.exitCode ?: "none"} timedOut=${v.timedOut} elapsed=${v.elapsedMs} ms · cmd=${v.command}")
            line("  stdout: ${v.stdout.trim().ifEmpty { "(empty)" }}")
            if (v.stderrTail.isNotBlank()) line("  stderr tail: ${v.stderrTail.trim().takeLast(1200)}")
        }
        val h = data.handshake
        if (h == null) {
            line("ACP initialize: NOT RUN")
        } else {
            line("ACP initialize: ${if (h.protocolVersion != null) "OK" else "INCOMPLETE"} · handshake=${h.elapsedMs} ms (target <${AcpHandshakeResult.HANDSHAKE_TARGET_MS} ms: ${if (h.withinTarget) "within target" else "SLOWER THAN TARGET (finding, not auto-fail)"}) · protocolVersion=${h.protocolVersion ?: "missing"}")
            line("  agentInfo: ${h.agentName ?: "?"} ${h.agentVersion ?: ""}".trimEnd())
            line("  capabilities: ${h.capabilitiesJson.take(3000)}")
            line("  authMethods: ${if (h.authMethods.isEmpty()) "(none)" else h.authMethods.joinToString("; ") { "${it.id} (${it.name})" }}")
            line("  malformed stdout lines: ${h.malformedLines}")
            line("  VmRSS after start: ${kbLabel(data.rssAfterStartKb)} · probe: ${data.rssAfterStartProbe ?: h.probeText}")
            if (h.stderrTail.isNotBlank()) line("  stderr tail: ${h.stderrTail.trim().takeLast(1200)}")
        }
        val s = data.session
        if (s == null) {
            line("session/new + config options: NOT RUN")
        } else {
            line("session/new: ${if (!s.sessionId.isNullOrBlank()) "OK" else "INCOMPLETE"} · elapsed=${s.elapsedMs} ms · sessionId=${s.sessionId ?: "missing"}")
            line("  real model config options: ${s.modelOptionValues.joinToString(", ").ifEmpty { "(no model option returned)" }}")
            line("  catalog IDs present (${s.catalogPresent.size}/${OpenCodeFreeModels.all.size}): ${s.catalogPresent.joinToString(", ").ifEmpty { "(none)" }}")
            line("  catalog IDs absent (${s.catalogAbsent.size}/${OpenCodeFreeModels.all.size}): ${s.catalogAbsent.joinToString(", ").ifEmpty { "(none)" }}")
            line("  mode options: current=${s.modesCurrent ?: s.modeOption?.currentValue ?: "-"} available=${(s.modesAvailable.map { it.first } + s.modeOption?.options?.map { it.first }.orEmpty()).distinct().joinToString(", ").ifEmpty { "-" }}")
            line("  all configOptions: ${s.configOptions.joinToString("; ") { o -> "${o.id}=${o.currentValue ?: "-"} [${o.options.joinToString(", ") { it.first }}]" }}")
            line("  malformed stdout lines: ${s.malformedLines}")
        }
        val idle = data.idle
        if (idle == null) {
            line("Idle 60 s RAM: NOT RUN")
        } else {
            line("Idle 60 s RAM: elapsed=${idle.elapsedMs} ms · samples=${idle.samples} · probe=${if (idle.probeAvailable) "available" else "UNAVAILABLE"} · end VmRSS=${kbLabel(idle.rssAfterKb)} max VmRSS=${kbLabel(idle.rssMaxKb)}")
            if (!idle.probeAvailable) line("  probe note: ${idle.probeText}")
        }
        renderPromptMeasurements(data.freePrompt)?.let { line("Prompt RAM during free test: $it") }
        renderPromptMeasurements(data.ownPrompt)?.let { line("Prompt RAM during custom-provider test: $it") }
        val st = data.stop
        if (st == null) {
            line("Stop + orphan check: NOT RUN")
        } else {
            line("Stop + orphan check: ${if (st.hadProcess) "process existed" else "no process was running"} · graceful=${st.graceful} forced=${st.forced} exit=${st.exitCode ?: "none"} stopElapsed=${st.stopElapsedMs} ms · leftover=${st.cleanLabel}")
            line("  probe: ${st.probeText}")
        }
        val missing = mutableListOf<String>()
        if (data.verify?.ok != true) missing += "runtime verified"
        if (v?.ok != true) missing += "opencode --version"
        if (data.procListing?.ok != true) missing += "jail ls /proc evidence"
        if (h?.protocolVersion == null) missing += "ACP initialize"
        if (s == null || s.sessionId.isNullOrBlank()) missing += "session/new"
        if (data.rssAfterStartKb == null) missing += "VmRSS after start"
        if (idle == null || idle.elapsedMs < IdleDiag.REQUIRED_MS) missing += "idle 60 s VmRSS"
        if (data.freePrompt?.rssMaxKb == null && data.ownPrompt?.rssMaxKb == null) missing += "VmRSS during prompt"
        if (st?.clean != true) missing += "clean stop / no orphans"
        line("Gate A automatic completeness: ${if (missing.isEmpty()) "ALL RECORDED — Muse review required" else "INCOMPLETE — missing: ${missing.joinToString(", ")}"}")

        section("GATE B1 — FREE MODEL ROTATION (live session/new models)")
        out.renderPrompt(data.freePrompt, "B1 free model")

        section("GATE B2 — CUSTOM PROVIDER (NUSA_OC_CUSTOM_API_KEY)")
        line("Provider saved: ${data.providerConfigured} · baseURL=${data.providerBaseUrl ?: "-"} · modelId=${data.providerModelId ?: "-"} · context=${data.providerContextTokens ?: "-"} · output=${data.providerOutputTokens ?: "-"} · API key: ${if (data.providerConfigured) "[present, stored encrypted; value never shown]" else "[none]"}")
        out.renderPrompt(data.ownPrompt, "B2 custom provider")

        line()
        line("END OF REPORT — secrets redacted; no secret values are included.")
        return redact(out.toString())
    }

    private fun renderSizes(s: OpenCodeSizes?): String =
        if (s == null) "NOT MEASURED"
        else "total=${formatBytes(s.totalBytes)} (runtime=${formatBytes(s.runtimeBytes)}, config=${formatBytes(s.configBytes)}, data=${formatBytes(s.dataBytes)}, cache=${formatBytes(s.cacheBytes)}, downloads=${formatBytes(s.downloadsBytes)})"

    private fun kbLabel(kb: Long?): String = if (kb == null) "unavailable" else "$kb kB (${formatBytes(kb * 1024L)})"

    private fun renderPromptMeasurements(p: PromptDiagResult?): String? {
        if (p == null) return null
        return if (!p.rssProbeAvailable) "probe unavailable (${p.rssMaxKb ?: "no samples"})"
        else "max VmRSS=${kbLabel(p.rssMaxKb)} last VmRSS=${kbLabel(p.rssLastKb)}"
    }

    private fun StringBuilder.renderPrompt(p: PromptDiagResult?, label: String) {
        if (p == null) {
            appendLine("$label: NOT RUN")
            return
        }
        appendLine("$label: ${p.statusLabel} · model=${p.model} · stopReason=${p.stopReason ?: "-"} · elapsed=${p.elapsedMs} ms · firstUpdate=${p.firstUpdateMs?.let { "$it ms" } ?: "-"} · updates=${p.updateCount} · permissionRequestsCancelled=${p.permissionRequestsCancelled} · malformedLines=${p.malformedLines}")
        appendLine("  text preview: ${p.text.trim().take(600).ifEmpty { "(empty)" }}")
        p.errorText?.takeIf { it.isNotBlank() }?.let { appendLine("  error: ${it.take(2000)}") }
        appendLine("  RAM probe: ${if (p.rssProbeAvailable) "max=${kbLabel(p.rssMaxKb)} last=${kbLabel(p.rssLastKb)}" else "unavailable"}")
        if (p.skippedModels.isNotEmpty()) {
            appendLine("  skipped (not in this run's live session/new list, never attempted): ${p.skippedModels.joinToString(", ")}")
        }
        if (p.attempts.isNotEmpty()) {
            appendLine("  attempts (${p.attempts.size}, in rotation order):")
            for (a in p.attempts) {
                val verdict = if (promptAttemptPassed(a.ok, a.text)) "REAL TEXT" else "FAILED (${a.failureKind})"
                appendLine("    - ${a.model}: $verdict · elapsed=${a.elapsedMs} ms · text preview: ${a.text.trim().take(200).ifEmpty { "(empty)" }}")
                a.errorText?.takeIf { it.isNotBlank() }?.let { appendLine("      error: ${it.take(1200)}") }
            }
            if (!promptAttemptPassed(p.ok, p.text)) {
                appendLine("  verdict: no free model tried returned real text (see per-model errors above); engine proof (Gate A) is unaffected.")
            }
        } else if (p.failureKind == PromptFailureKind.AUTH_OR_LIMIT) {
            appendLine("  verdict: provider proof failed (auth/login/limit); engine proof (Gate A) is unaffected.")
        }
    }
}
