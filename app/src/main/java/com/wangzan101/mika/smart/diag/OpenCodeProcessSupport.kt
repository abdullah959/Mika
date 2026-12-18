package com.wangzan101.mika.smart.diag

import com.wangzan101.mika.cap.sandbox.OpenCodeProcess
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import kotlin.concurrent.thread

/** Replaces explicit secret values in logs/reports with `[redacted]`. */
class SecretRedactor(secrets: List<String> = emptyList()) {
    @Volatile private var values: List<String> = clean(secrets)

    fun setSecrets(secrets: List<String>) {
        values = clean(secrets)
    }

    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        for (s in values) {
            if (s.isNotEmpty()) out = out.replace(s, "[redacted]")
        }
        return out
    }

    private fun clean(list: List<String>): List<String> =
        list.map { it.trim() }.filter { it.length >= 3 }.distinct().sortedByDescending { it.length }
}

/** Bounded stderr tail for OpenCode; secrets are redacted before being kept. */
class RedactedTailBuffer(
    private val maxChars: Int = 16_000,
    val redactor: SecretRedactor = SecretRedactor(),
) {
    private val sb = StringBuilder()

    fun setSecrets(secrets: List<String>) = redactor.setSecrets(secrets)

    @Synchronized
    fun append(text: String) {
        if (text.isEmpty()) return
        sb.append(redactor.redact(text))
        if (sb.length > maxChars * 2) sb.delete(0, sb.length - maxChars)
    }

    @Synchronized
    fun text(): String = redactor.redact(sb.toString().takeLast(maxChars))

    @Synchronized
    fun clear() {
        sb.setLength(0)
    }
}

data class StopOutcome(
    val exitCode: Int?,
    val graceful: Boolean,
    val forced: Boolean,
    val elapsedMs: Long,
)

/**
 * Wraps an [OpenCodeProcess] with separate stdout (ACP), stdin, and a daemon that drains stderr
 * into a bounded redacted tail. Closing/stopping always targets the whole PRoot launcher tree.
 */
class OpenCodeProcessTransport(
    private val process: OpenCodeProcess,
    secrets: List<String> = emptyList(),
) : Closeable {
    val stderrBuffer = RedactedTailBuffer().apply { setSecrets(secrets) }
    val input = process.stdout
    val output: OutputStream get() = process.stdin

    private val stderrThread = thread(isDaemon = true, name = "mika-opencode-stderr") { drainStderr() }

    private fun drainStderr() {
        try {
            InputStreamReader(process.stderr, Charsets.UTF_8).use { reader ->
                val buf = CharArray(4096)
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    if (n > 0) stderrBuffer.append(String(buf, 0, n))
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun exitCode(): Int? = runCatching { process.awaitExit(0) }.getOrNull()

    /** Waits up to [timeoutMs] for natural exit without closing stdin; null means still running. */
    fun awaitExit(timeoutMs: Long): Int? = runCatching { process.awaitExit(timeoutMs) }.getOrNull()

    fun stderrTail(): String = stderrBuffer.text()

    fun closeInput() {
        runCatching { process.stdin.close() }
    }

    /** Closes stdin, waits for natural exit, then force-stops the launcher tree if needed. */
    fun gracefulStop(graceMs: Long = 4_000, killWaitMs: Long = 3_000): StopOutcome {
        val begin = System.nanoTime()
        closeInput()
        val natural = runCatching { process.awaitExit(graceMs) }.getOrNull()
        if (natural != null) {
            runCatching { stderrThread.join(400) }
            runCatching { process.close() }
            return StopOutcome(natural, graceful = true, forced = false, elapsedMs = (System.nanoTime() - begin) / 1_000_000)
        }
        runCatching { process.close() }
        val killed = runCatching { process.awaitExit(killWaitMs) }.getOrNull()
        runCatching { stderrThread.join(200) }
        return StopOutcome(killed, graceful = false, forced = true, elapsedMs = (System.nanoTime() - begin) / 1_000_000)
    }

    /** Diagnostic kill -9 test: SIGKILL launcher tree and wait for the process handle to exit. */
    fun killForcibly(waitMs: Long = 3_000): StopOutcome {
        val begin = System.nanoTime()
        closeInput()
        val code = runCatching { process.killForcibly() }.getOrNull() ?: runCatching { process.awaitExit(waitMs) }.getOrNull()
        runCatching { stderrThread.join(200) }
        return StopOutcome(code, graceful = false, forced = true, elapsedMs = (System.nanoTime() - begin) / 1_000_000)
    }

    fun forceClose() {
        runCatching { process.close() }
    }

    override fun close() = forceClose()
}

data class ProcStatusEntry(
    val pid: Long,
    val cmdline: String,
    val rssKb: Long?,
    val hwmKb: Long?,
)

data class OpenCodeProcessSnapshot(
    val available: Boolean,
    val error: String? = null,
    val entries: List<ProcStatusEntry> = emptyList(),
    val openCodeRssKb: Long? = null,
    val openCodeHwmKb: Long? = null,
    val treeRssKb: Long? = null,
) {
    fun describe(): String = if (!available) {
        "process scan unavailable (${error ?: "/proc unreadable"})"
    } else if (entries.isEmpty()) {
        "none"
    } else {
        entries.joinToString("; ") { e ->
            val rss = e.rssKb?.let { " RSS=${it}kB" } ?: ""
            val hwm = e.hwmKb?.let { " HWM=${it}kB" } ?: ""
            "pid=${e.pid} ${e.cmdline}$rss$hwm".take(180)
        }
    }
}

/**
 * Scans `/proc` (same-UID entries visible to the app) for the OpenCode executable path. Returns tri-state availability
 * so "clean exit" is never claimed when the scan itself is unavailable.
 */
object OpenCodeProcessProbe {
    private const val OPEN_CODE_MARKER = "/opt/nusa/opencode/opencode"

    fun snapshot(): OpenCodeProcessSnapshot {
        val proc = File("/proc")
        val dirs = runCatching { proc.listFiles() }.getOrNull()
            ?: return OpenCodeProcessSnapshot(false, "cannot list /proc")
        if (dirs.isEmpty()) return OpenCodeProcessSnapshot(false, "/proc is empty")
        val found = mutableListOf<ProcStatusEntry>()
        var sawReadable = false
        for (d in dirs) {
            if (!d.name.all { it.isDigit() }) continue
            val cmd = readCmdline(File(d, "cmdline")) ?: continue
            sawReadable = true
            if (!cmd.contains(OPEN_CODE_MARKER)) continue
            val st = readStatus(File(d, "status"))
            found += ProcStatusEntry(d.name.toLongOrNull() ?: continue, cmd, st.first, st.second)
        }
        if (!sawReadable) return OpenCodeProcessSnapshot(false, "no readable /proc/<pid>/cmdline entries")
        val openCode = found.filter { it.cmdline.contains(OPEN_CODE_MARKER) }
        val rssSum: (List<ProcStatusEntry>) -> Long? = { list ->
            val values = list.mapNotNull { it.rssKb }
            if (values.isEmpty()) null else values.sum()
        }
        val hwm = openCode.mapNotNull { it.hwmKb }.maxOrNull()
        return OpenCodeProcessSnapshot(
            available = true,
            entries = found.sortedBy { it.pid },
            openCodeRssKb = rssSum(openCode),
            openCodeHwmKb = hwm,
            treeRssKb = rssSum(found),
        )
    }

    private fun readCmdline(file: File): String? {
        if (!file.isFile || file.length() == 0L) return null
        return runCatching {
            val bytes = file.readBytes()
            val text = String(bytes, Charsets.UTF_8).replace('\u0000', ' ').trim()
            if (text.isEmpty()) null else text
        }.getOrNull()
    }

    private fun readStatus(file: File): Pair<Long?, Long?> {
        if (!file.isFile) return null to null
        var rss: Long? = null
        var hwm: Long? = null
        runCatching {
            for (line in file.readLines()) {
                if (line.startsWith("VmRSS:")) rss = line.removePrefix("VmRSS:").trim().substringBefore(' ').toLongOrNull()
                if (line.startsWith("VmHWM:")) hwm = line.removePrefix("VmHWM:").trim().substringBefore(' ').toLongOrNull()
            }
        }
        return rss to hwm
    }
}
