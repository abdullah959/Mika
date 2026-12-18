package com.wangzan101.mika.smart.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.smart.OpenCodeFreeModels
import com.wangzan101.mika.smart.diag.AcpHandshakeResult
import com.wangzan101.mika.smart.diag.OpenCodeDiagController
import com.wangzan101.mika.smart.diag.OpenCodeDiagState
import com.wangzan101.mika.smart.diag.PromptDiagResult
import com.wangzan101.mika.smart.diag.openCodePreviewLabelNeeded
import com.wangzan101.mika.smart.runtime.OpenCodeConfigWriter
import com.wangzan101.mika.smart.runtime.OpenCodeInstallProgress
import com.wangzan101.mika.smart.runtime.OpenCodeRuntimeLock
import com.wangzan101.mika.smart.runtime.OpenCodeSizes
import com.wangzan101.mika.smart.runtime.formatBytes
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.LoadingNote
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.NoticeBanner
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * WP2 diagnostic screen (Settings › Model › OpenCode models › OpenCode engine diagnostics).
 * Every engine action is an explicit tap; leaving the screen stops any live OpenCode process.
 */
@Composable
fun OpenCodeDiagScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val controller = remember(context) { OpenCodeDiagController.create(context) }
    val state by controller.state.collectAsState()
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    val c = MikaTheme.colors
    var confirmDeleteData by remember { mutableStateOf(false) }

    PageScaffold(stringResource(R.string.opencode_diag_title), onBack) {
        if (openCodePreviewLabelNeeded(state.runtime)) {
            NoticeBanner(
                stringResource(R.string.opencode_diag_preview_label),
                Modifier.testTag("opencode-diag-preview"),
                tone = TileTone.Warn,
            )
        }
        Text(
            stringResource(R.string.opencode_diag_intro),
            Modifier.padding(top = 8.dp, bottom = 4.dp),
            style = MikaType.Hint,
            color = c.ink3,
        )

        if (state.busy) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("opencode-diag-busy"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                Text(state.busyLabel ?: stringResource(R.string.opencode_diag_busy), style = MikaType.Caption, color = c.ink2)
            }
        }

        state.error?.let { err ->
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NoticeBanner(
                    "${err.title}\n${err.message}",
                    Modifier.testTag("opencode-diag-error"),
                    tone = TileTone.Bad,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    err.retry?.let { retry ->
                        MikaButton(
                            stringResource(R.string.opencode_diag_retry),
                            { controller.retry(retry) },
                            Modifier.weight(1f).testTag("opencode-diag-retry"),
                            kind = ButtonKind.Primary,
                            size = ButtonSize.Medium,
                        )
                    }
                    MikaButton(
                        stringResource(R.string.opencode_diag_dismiss),
                        { controller.dismissError() },
                        Modifier.weight(1f).testTag("opencode-diag-error-dismiss"),
                        kind = ButtonKind.Tonal,
                        size = ButtonSize.Medium,
                    )
                }
            }
        }

        RuntimeSection(state, controller)
        EngineActionsSection(state, controller)
        EngineResultsSection(state)
        ProviderSection(state, controller)
        StorageSection(state, controller) { confirmDeleteData = true }
        ReportSection(state, controller, context)
    }

    if (confirmDeleteData) {
        MikaDialog(
            onDismissRequest = { confirmDeleteData = false },
            title = { Text(stringResource(R.string.opencode_diag_remove_confirm_title)) },
            text = { Text(stringResource(R.string.opencode_diag_remove_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteData = false
                    controller.removeRuntime(deleteData = true)
                }, modifier = Modifier.testTag("opencode-diag-remove-confirm")) {
                    Text(stringResource(R.string.opencode_diag_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteData = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun RuntimeSection(state: OpenCodeDiagState, controller: OpenCodeDiagController) {
    val c = MikaTheme.colors
    GroupLabel(stringResource(R.string.opencode_diag_section_runtime))
    GroupCard(Modifier.testTag("opencode-diag-runtime")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.runtimeChecked) {
                LoadingNote(stringResource(R.string.opencode_diag_runtime_checking))
            } else {
                val v = state.runtime
                if (v?.ok == true) {
                    NoticeBanner(stringResource(R.string.opencode_diag_runtime_verified), tone = TileTone.Ok)
                } else {
                    NoticeBanner(
                        stringResource(R.string.opencode_diag_runtime_missing) + (v?.reason?.let { "\n$it" } ?: ""),
                        Modifier.testTag("opencode-diag-runtime-bad"),
                        tone = TileTone.Bad,
                    )
                }
                Text(
                    "OpenCode v${OpenCodeRuntimeLock.VERSION} · pinned ${OpenCodeRuntimeLock.ASSET} · extracted binary ${formatBytes(OpenCodeRuntimeLock.UNPACKED_BINARY_BYTES)} · ELF ${OpenCodeRuntimeLock.ELF_INTERPRETER}",
                    style = MikaType.Hint, color = c.ink3,
                )
                Text(
                    stringResource(
                        R.string.opencode_diag_install_download,
                        formatBytes(OpenCodeRuntimeLock.ARCHIVE_BYTES),
                        formatBytes(OpenCodeRuntimeLock.UNPACKED_BINARY_BYTES),
                    ),
                    style = MikaType.Hint, color = c.ink3,
                )
                val progress = state.installProgress
                if (state.installing && progress != null) {
                    val detail = when (progress.phase) {
                        OpenCodeInstallProgress.Phase.DOWNLOADING ->
                            " · ${progress.percent}% · ${formatBytes(progress.bytes)} / ${formatBytes(progress.total)}"
                        else -> ""
                    }
                    Text(
                        "Install: ${progress.phase}$detail",
                        style = MikaType.Caption, color = c.accent,
                        modifier = Modifier.testTag("opencode-diag-install-progress"),
                    )
                    MikaButton(
                        stringResource(R.string.opencode_diag_cancel),
                        { controller.cancelCurrentOperation() },
                        Modifier.fillMaxWidth().testTag("opencode-diag-cancel"),
                        kind = ButtonKind.Tonal,
                        size = ButtonSize.Medium,
                    )
                }
                state.lastInstall?.let { out ->
                    Text(
                        "Last install: ${if (out.alreadyInstalled) "already installed / verified" else "downloaded + extracted"} · archive ${formatBytes(out.archiveBytes)} · extracted ${formatBytes(out.extractedBytes)} · runtime dir ${formatBytes(out.runtimeBytes)}",
                        style = MikaType.Hint, color = c.ink3,
                        modifier = Modifier.testTag("opencode-diag-install-result"),
                    )
                }
                state.runtimeState?.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text("Last installer error: $err", style = MikaType.Hint, color = c.bad)
                }
                MikaButton(
                    stringResource(R.string.opencode_diag_install_button),
                    { controller.installRuntime() },
                    Modifier.fillMaxWidth().testTag("opencode-diag-install"),
                    kind = ButtonKind.Primary,
                    size = ButtonSize.Medium,
                    enabled = !state.busy,
                )
            }
        }
    }
}

@Composable
private fun EngineActionsSection(state: OpenCodeDiagState, controller: OpenCodeDiagController) {
    val c = MikaTheme.colors
    GroupLabel(stringResource(R.string.opencode_diag_section_engine))
    GroupCard(Modifier.testTag("opencode-diag-engine")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val engineLine = when {
                state.engineAlive -> stringResource(R.string.opencode_diag_engine_running, state.engineModel ?: "-")
                state.handshake != null || state.session != null || state.stop != null -> stringResource(R.string.opencode_diag_engine_stopped)
                else -> stringResource(R.string.opencode_diag_engine_not_started)
            }
            Text(engineLine, style = MikaType.Caption, color = if (state.engineAlive) c.ok else c.ink3, modifier = Modifier.testTag("opencode-diag-engine-state"))
            Text(stringResource(R.string.opencode_diag_engine_note), style = MikaType.Hint, color = c.ink3)
            DiagButton(R.string.opencode_diag_version_button, "opencode-diag-version", !state.busy) { controller.runVersionCheck() }
            DiagButton(R.string.opencode_diag_init_button, "opencode-diag-init", !state.busy) { controller.initializeAcp() }
            DiagButton(R.string.opencode_diag_session_button, "opencode-diag-session", !state.busy) { controller.newSession() }
            DiagButton(R.string.opencode_diag_prompt_free_button, "opencode-diag-prompt-free", !state.busy) { controller.runFreePrompt() }
            DiagButton(R.string.opencode_diag_prompt_own_button, "opencode-diag-prompt-own", !state.busy) { controller.runOwnPrompt() }
            DiagButton(R.string.opencode_diag_idle_button, "opencode-diag-idle", !state.busy) { controller.measureIdle60() }
            val stopping = state.busy && state.busyLabel?.startsWith("Stopping") == true
            DiagButton(R.string.opencode_diag_stop_button, "opencode-diag-stop", !stopping, kind = ButtonKind.Secondary) { controller.stopAndVerify() }
        }
    }
}

@Composable
private fun DiagButton(
    textRes: Int,
    tag: String,
    enabled: Boolean,
    kind: ButtonKind = ButtonKind.Tonal,
    onClick: () -> Unit,
) {
    MikaButton(
        stringResource(textRes),
        onClick,
        Modifier.fillMaxWidth().testTag(tag),
        kind = kind,
        size = ButtonSize.Medium,
        enabled = enabled,
    )
}

@Composable
private fun EngineResultsSection(state: OpenCodeDiagState) {
    val hasAny = state.versionResult != null || state.procListing != null || state.handshake != null || state.session != null ||
        state.freePrompt != null || state.ownPrompt != null || state.idle != null || state.stop != null
    if (!hasAny) return
    GroupLabel(stringResource(R.string.opencode_diag_section_results))
    state.versionResult?.let { v ->
        ResultCard("opencode-diag-result-version", R.string.opencode_diag_version_result, buildList {
            add("exit=${v.exitCode ?: "none"} · timedOut=${v.timedOut} · elapsed=${v.elapsedMs} ms · ${if (v.ok) "OK" else "FAILED"}")
            add("stdout: ${v.stdout.ifEmpty { "(empty)" }}")
            if (v.stderrTail.isNotBlank()) add("stderr tail: ${v.stderrTail.takeLast(600)}")
        })
    }
    val procBlocker = stringResource(R.string.opencode_diag_proc_blocker)
    state.procListing?.let { p ->
        ResultCard("opencode-diag-result-proc", R.string.opencode_diag_proc_result, buildList {
            add("ls /proc: ${if (p.ok) "OK" else "FAILED"} · exit=${p.exitCode ?: "none"} · timedOut=${p.timedOut} · elapsed=${p.elapsedMs} ms · ${p.command}")
            add("Visible: ${p.output.trim().replace('\n', ' ').ifEmpty { "(empty)" }}")
            if (p.stderrTail.isNotBlank()) add("stderr tail: ${p.stderrTail.takeLast(600)}")
            add(procBlocker)
        })
    }
    state.handshake?.let { h ->
        ResultCard("opencode-diag-result-handshake", R.string.opencode_diag_handshake_result, buildList {
            add("handshake=${h.elapsedMs} ms · target <${AcpHandshakeResult.HANDSHAKE_TARGET_MS} ms · ${if (h.withinTarget) "within target" else "slower than target (finding, not auto-fail)"}")
            add("protocolVersion=${h.protocolVersion} · agent=${h.agentName ?: "?"} ${h.agentVersion ?: ""}".trimEnd())
            add("authMethods: ${if (h.authMethods.isEmpty()) "(none)" else h.authMethods.joinToString(", ") { it.id }}")
            add("capabilities: ${h.capabilitiesJson.take(700)}")
            if (h.malformedLines > 0) add("malformed stdout lines: ${h.malformedLines}")
            if (h.stderrTail.isNotBlank()) add("stderr tail: ${h.stderrTail.takeLast(600)}")
        })
        val rss = state.rssAfterStartKb ?: h.rssKb
        ResultCard("opencode-diag-result-rss-start", R.string.opencode_diag_rss_start_result, listOf(
            if (rss == null) "VmRSS after start: unavailable · ${state.rssAfterStartProbe ?: h.probeText}"
            else "VmRSS after start: $rss kB (${formatBytes(rss * 1024L)}) · ${state.rssAfterStartProbe ?: h.probeText}",
        ))
    }
    state.session?.let { s ->
        ResultCard("opencode-diag-result-session", R.string.opencode_diag_session_result, buildList {
            add("sessionId=${s.sessionId ?: "missing"} · elapsed=${s.elapsedMs} ms")
            add("Real model config options: ${s.modelOptionValues.joinToString(", ").ifEmpty { "(none returned)" }}")
            add("Catalog IDs present (${s.catalogPresent.size}/${OpenCodeFreeModels.all.size}): ${s.catalogPresent.joinToString(", ").ifEmpty { "(none)" }}")
            add("Catalog IDs absent (${s.catalogAbsent.size}/${OpenCodeFreeModels.all.size}): ${s.catalogAbsent.joinToString(", ").ifEmpty { "(none)" }}")
            add("Modes: current ${s.modesCurrent ?: s.modeOption?.currentValue ?: "-"} · available ${(s.modesAvailable.map { it.first } + s.modeOption?.options?.map { it.first }.orEmpty()).distinct().joinToString(", ").ifEmpty { "-" }}")
            add("All configOptions: ${s.configOptions.joinToString("; ") { o -> "${o.id}=${o.currentValue ?: "-"} [${o.options.joinToString(", ") { it.first }}]" }}")
            if (s.malformedLines > 0) add("malformed stdout lines: ${s.malformedLines}")
        })
    }
    state.freePrompt?.let { p -> PromptResultCard("opencode-diag-result-free", R.string.opencode_diag_free_result, p) }
    state.ownPrompt?.let { p -> PromptResultCard("opencode-diag-result-own", R.string.opencode_diag_own_result, p) }
    state.idle?.let { i ->
        ResultCard("opencode-diag-result-idle", R.string.opencode_diag_idle_result, buildList {
            add("elapsed=${i.elapsedMs} ms · samples=${i.samples} · probe=${if (i.probeAvailable) "available" else "UNAVAILABLE"}")
            add("VmRSS end: ${i.rssAfterKb?.let { "$it kB (${formatBytes(it * 1024L)})" } ?: "unavailable"} · max: ${i.rssMaxKb?.let { "$it kB" } ?: "unavailable"}")
            if (!i.probeAvailable) add("probe note: ${i.probeText}")
        })
    }
    state.stop?.let { s ->
        ResultCard("opencode-diag-result-stop", R.string.opencode_diag_stop_result, buildList {
            if (!s.hadProcess) add("No OpenCode process was running when Stop was tapped.")
            else add("Started stop on live process · exit=${s.exitCode ?: "none"} · graceful=${s.graceful} · forced=${s.forced} · elapsed=${s.stopElapsedMs} ms")
            add("Leftover processes after stop: ${s.cleanLabel}")
            add("Probe: ${s.probeText}")
        })
    }
}

@Composable
private fun PromptResultCard(tag: String, titleRes: Int, p: PromptDiagResult) {
    ResultCard(tag, titleRes, buildList {
        add("${p.statusLabel} · model=${p.model}")
        add("stopReason=${p.stopReason ?: "-"} · elapsed=${p.elapsedMs} ms · firstUpdate=${p.firstUpdateMs?.let { "$it ms" } ?: "-"} · updates=${p.updateCount} · permissionsCancelled=${p.permissionRequestsCancelled}")
        add("text: ${p.text.trim().take(1200).ifEmpty { "(empty)" }}")
        if (!p.errorText.isNullOrBlank()) add("error: ${p.errorText}")
        add(
            if (p.rssProbeAvailable) "RAM during prompt: max VmRSS=${p.rssMaxKb?.let { "$it kB" } ?: "unavailable"} · last=${p.rssLastKb?.let { "$it kB" } ?: "unavailable"}"
            else "RAM during prompt: probe unavailable",
        )
    })
}

@Composable
private fun ResultCard(tag: String, titleRes: Int, lines: List<String>) {
    val c = MikaTheme.colors
    GroupCard {
        Column(Modifier.fillMaxWidth().padding(16.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(titleRes), style = MikaType.BodyStrong, color = c.ink)
            lines.forEach { line ->
                Text(line, style = MikaType.Hint, color = c.ink2)
            }
        }
    }
}

@Composable
private fun ProviderSection(state: OpenCodeDiagState, controller: OpenCodeDiagController) {
    val c = MikaTheme.colors
    var url by rememberSaveable { mutableStateOf("") }
    var modelId by rememberSaveable { mutableStateOf("") }
    var contextTokens by rememberSaveable { mutableStateOf("") }
    var outputTokens by rememberSaveable { mutableStateOf("") }
    // The key stays in plain memory only: never in saved-state, so it cannot land in a state bundle.
    var apiKey by remember { mutableStateOf("") }
    LaunchedEffect(state.provider?.baseUrl, state.provider?.modelId, state.provider?.contextTokens, state.provider?.outputTokens) {
        if (url.isEmpty()) url = state.provider?.baseUrl.orEmpty()
        if (modelId.isEmpty()) modelId = state.provider?.modelId.orEmpty()
        if (contextTokens.isEmpty()) {
            contextTokens = (state.provider?.contextTokens ?: OpenCodeConfigWriter.CUSTOM_MODEL_CONTEXT).toString()
        }
        if (outputTokens.isEmpty()) {
            outputTokens = (state.provider?.outputTokens ?: OpenCodeConfigWriter.CUSTOM_MODEL_OUTPUT).toString()
        }
    }
    GroupLabel(stringResource(R.string.opencode_diag_section_provider))
    GroupCard(Modifier.testTag("opencode-diag-provider")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val saved = state.provider
            Text(
                if (saved != null) stringResource(
                    R.string.opencode_diag_provider_saved,
                    saved.baseUrl,
                    saved.modelId,
                    saved.contextTokens,
                    saved.outputTokens,
                )
                else stringResource(R.string.opencode_diag_provider_none),
                style = MikaType.Caption,
                color = if (saved != null) c.ok else c.ink3,
                modifier = Modifier.testTag("opencode-diag-provider-state"),
            )
            MikaTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth().testTag("opencode-diag-provider-url"),
                label = { Text(stringResource(R.string.opencode_diag_provider_url)) },
                placeholder = { Text("https://api.example.com/v1") },
                singleLine = true,
                enabled = !state.busy,
            )
            MikaTextField(
                value = modelId,
                onValueChange = { modelId = it },
                modifier = Modifier.fillMaxWidth().testTag("opencode-diag-provider-model"),
                label = { Text(stringResource(R.string.opencode_diag_provider_model)) },
                placeholder = { Text("provider-model-id") },
                singleLine = true,
                enabled = !state.busy,
            )
            MikaTextField(
                value = contextTokens,
                onValueChange = { contextTokens = it.filter(Char::isDigit).take(9) },
                modifier = Modifier.fillMaxWidth().testTag("opencode-diag-provider-context"),
                label = { Text(stringResource(R.string.opencode_diag_provider_context)) },
                placeholder = { Text(OpenCodeConfigWriter.CUSTOM_MODEL_CONTEXT.toString()) },
                singleLine = true,
                enabled = !state.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            MikaTextField(
                value = outputTokens,
                onValueChange = { outputTokens = it.filter(Char::isDigit).take(6) },
                modifier = Modifier.fillMaxWidth().testTag("opencode-diag-provider-output"),
                label = { Text(stringResource(R.string.opencode_diag_provider_output)) },
                placeholder = { Text(OpenCodeConfigWriter.CUSTOM_MODEL_OUTPUT.toString()) },
                singleLine = true,
                enabled = !state.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Text(stringResource(R.string.opencode_diag_provider_limits_hint), style = MikaType.Hint, color = c.ink3)
            MikaTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth().testTag("opencode-diag-provider-key"),
                label = { Text(stringResource(R.string.opencode_diag_provider_key)) },
                placeholder = { Text("sk-…") },
                singleLine = true,
                secret = true,
                enabled = !state.busy,
            )
            Text(stringResource(R.string.opencode_diag_provider_hint), style = MikaType.Hint, color = c.ink3)
            MikaButton(
                stringResource(R.string.opencode_diag_provider_save),
                {
                    // Keep the masked key in the field after saving: clearing it looked like the
                    // save had failed and forced the user to re-enter the key. The controller keeps
                    // it encrypted on disk and only in memory here; "Clear saved provider" wipes both.
                    val context = contextTokens.trim().toIntOrNull() ?: OpenCodeConfigWriter.CUSTOM_MODEL_CONTEXT
                    val output = outputTokens.trim().toIntOrNull() ?: OpenCodeConfigWriter.CUSTOM_MODEL_OUTPUT
                    controller.saveProvider(url, modelId, apiKey, context, output)
                },
                Modifier.fillMaxWidth().testTag("opencode-diag-provider-save"),
                kind = ButtonKind.Primary,
                size = ButtonSize.Medium,
                enabled = !state.busy,
            )
            MikaButton(
                stringResource(R.string.opencode_diag_provider_clear),
                {
                    controller.clearProvider()
                    apiKey = ""
                },
                Modifier.fillMaxWidth().testTag("opencode-diag-provider-clear"),
                kind = ButtonKind.Tonal,
                size = ButtonSize.Medium,
                enabled = !state.busy && (state.provider != null || apiKey.isNotEmpty()),
            )
            state.providerNotice?.let { notice ->
                val bad = notice.startsWith("Could not")
                Text(
                    notice,
                    style = MikaType.Hint,
                    color = if (bad) c.bad else c.ink3,
                    modifier = Modifier.testTag("opencode-diag-provider-notice"),
                )
            }
        }
    }
}

private fun sizesLine(s: OpenCodeSizes): String =
    "runtime ${formatBytes(s.runtimeBytes)} · config ${formatBytes(s.configBytes)} · data ${formatBytes(s.dataBytes)} · cache ${formatBytes(s.cacheBytes)} · downloads ${formatBytes(s.downloadsBytes)} · total ${formatBytes(s.totalBytes)}"

@Composable
private fun StorageSection(state: OpenCodeDiagState, controller: OpenCodeDiagController, onRemoveAll: () -> Unit) {
    val c = MikaTheme.colors
    GroupLabel(stringResource(R.string.opencode_diag_section_storage))
    GroupCard(Modifier.testTag("opencode-diag-storage")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val sizes = state.sizes ?: OpenCodeSizes()
            Text("Used: ${sizesLine(sizes)}", style = MikaType.Hint, color = c.ink2, modifier = Modifier.testTag("opencode-diag-sizes"))
            state.sizesBaseline?.let { b ->
                Text(
                    "Baseline ${formatBytes(b.totalBytes)} → after install ${state.sizesAfterInstall?.let { formatBytes(it.totalBytes) } ?: "not measured"} → after ACP start ${state.sizesAfterAcpStart?.let { formatBytes(it.totalBytes) } ?: "not measured"}",
                    style = MikaType.Hint, color = c.ink3,
                    modifier = Modifier.testTag("opencode-diag-size-growth"),
                )
            }
            state.lastRemoval?.let { r ->
                Text(
                    "Removed. Before: ${formatBytes(r.before.totalBytes)} → after: ${formatBytes(r.after.totalBytes)}. ${if (r.keptData) "OpenCode data/config kept." else "OpenCode data/config deleted."}",
                    style = MikaType.Hint, color = c.ink2,
                    modifier = Modifier.testTag("opencode-diag-removal"),
                )
            }
            MikaButton(
                stringResource(R.string.opencode_diag_remove_keep),
                { controller.removeRuntime(deleteData = false) },
                Modifier.fillMaxWidth().testTag("opencode-diag-remove-keep"),
                kind = ButtonKind.Tonal,
                size = ButtonSize.Medium,
                enabled = !state.busy,
            )
            MikaButton(
                stringResource(R.string.opencode_diag_remove_all),
                onRemoveAll,
                Modifier.fillMaxWidth().testTag("opencode-diag-remove-all"),
                kind = ButtonKind.Tonal,
                size = ButtonSize.Medium,
                enabled = !state.busy,
            )
        }
    }
}

@Composable
private fun ReportSection(state: OpenCodeDiagState, controller: OpenCodeDiagController, context: Context) {
    val c = MikaTheme.colors
    GroupLabel(stringResource(R.string.opencode_diag_section_report))
    GroupCard(Modifier.testTag("opencode-diag-report-card")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.opencode_diag_report_hint), style = MikaType.Hint, color = c.ink3)
            MikaButton(
                stringResource(R.string.opencode_diag_report_button),
                {
                    val report = controller.generateReport()
                    runCatching {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Nusa OpenCode gate report", report))
                    }
                    Toast.makeText(context, R.string.opencode_diag_report_copied, Toast.LENGTH_SHORT).show()
                },
                Modifier.fillMaxWidth().testTag("opencode-diag-copy-report"),
                kind = ButtonKind.Primary,
                size = ButtonSize.Medium,
                enabled = !state.busy,
            )
            val report = state.report
            if (report == null) {
                Text(stringResource(R.string.opencode_diag_report_empty), style = MikaType.Hint, color = c.ink3)
            } else {
                Text(stringResource(R.string.opencode_diag_report_preview), style = MikaType.BodyStrong, color = c.ink)
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 360.dp)
                        .background(c.fill, MikaShapes.Chip)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                        .testTag("opencode-diag-report"),
                ) {
                    Text(report, fontFamily = FontFamily.Monospace, style = MikaType.Hint, color = c.ink2)
                }
            }
        }
    }
}
