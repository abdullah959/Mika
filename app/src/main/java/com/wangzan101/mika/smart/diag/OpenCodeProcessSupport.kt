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
    val ppid: Long? = null,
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
 *
 * Note: procfs reports `st_size = 0` for `/proc/<pid>/cmdline` even when it has content, so the file must be read
 * without checking `File.length()`. Descendants found through `PPid` (tool shells, helpers) count toward the tree
 * and leftover checks.
 */
object OpenCodeProcessProbe {
    private const val OPEN_CODE_MARKER = "/opt/nusa/opencode/opencode"
    private const val OPEN_CODE_GUEST_DIR = "/opt/nusa/opencode/"

    private data class ProcStatus(val ppid: Long?, val rssKb: Long?, val hwmKb: Long?)

    fun snapshot(procRoot: File = File("/proc")): OpenCodeProcessSnapshot {
        val dirs = runCatching { procRoot.listFiles() }.getOrNull()
            ?: return OpenCodeProcessSnapshot(false, "cannot list /proc")
        if (dirs.isEmpty()) return OpenCodeProcessSnapshot(false, "/proc is empty")
        val all = mutableListOf<ProcStatusEntry>()
        val roots = mutableSetOf<Long>()
        var sawReadable = false
        for (d in dirs) {
            if (!d.name.all { it.isDigit() }) continue
            val pid = d.name.toLongOrNull() ?: continue
            val cmd = readCmdlineOrNull(File(d, "cmdline"))
            val comm = readCommOrNull(File(d, "comm"))
            val st = readStatus(File(d, "status"))
            if (cmd == null && comm == null && st == null) continue
            if (cmd != null) sawReadable = true
            val rawCmd = cmd.orEmpty()
            val cmdline = rawCmd.ifEmpty { comm.orEmpty() }
            val entry = ProcStatusEntry(pid, cmdline, st?.rssKb, st?.hwmKb, st?.ppid)
            all += entry
            val isOpenCode = rawCmd.contains(OPEN_CODE_MARKER) ||
                rawCmd.startsWith(OPEN_CODE_GUEST_DIR) ||
                comm == "opencode"
            if (isOpenCode) roots += pid
        }
        if (!sawReadable) return OpenCodeProcessSnapshot(false, "no readable /proc/<pid>/cmdline entries")
        // Add every descendant of an OpenCode process (PPid chain), so tool shells/helpers are measured
        // and checked for leftovers too.
        val tree = roots.toMutableSet()
        var grew = true
        while (grew) {
            grew = false
            for (e in all) {
                val parent = e.ppid ?: continue
                if (parent in tree && e.pid !in tree) {
                    tree += e.pid
                    grew = true
                }
            }
        }
        val openCode = all.filter { it.pid in roots }
        val treeEntries = all.filter { it.pid in tree }.sortedBy { it.pid }
        val rssSum: (List<ProcStatusEntry>) -> Long? = { list ->
            val values = list.mapNotNull { it.rssKb }
            if (values.isEmpty()) null else values.sum()
        }
        val hwm = openCode.mapNotNull { it.hwmKb }.maxOrNull()
        return OpenCodeProcessSnapshot(
            available = true,
            entries = treeEntries,
            openCodeRssKb = rssSum(openCode),
            openCodeHwmKb = hwm,
            treeRssKb = rssSum(treeEntries),
        )
    }

    /** Readable-but-empty cmdline returns "" ; unreadable/missing returns null. Never uses File.length() (procfs = 0). */
    private fun readCmdlineOrNull(file: File): String? {
        if (!file.isFile) return null
        return runCatching {
            val bytes = file.readBytes()
            String(bytes, Charsets.UTF_8).replace('\u0000', ' ').trim()
        }.getOrNull()
    }

    private fun readCommOrNull(file: File): String? {
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8).trim().ifEmpty { null } }.getOrNull()
    }

    private fun readStatus(file: File): ProcStatus? {
        if (!file.isFile) return null
        return runCatching {
            var ppid: Long? = null
            var rss: Long? = null
            var hwm: Long? = null
            var any = false
            file.forEachLine { line ->
                when {
                    line.startsWith("PPid:") -> {
                        ppid = line.removePrefix("PPid:").trim().toLongOrNull()
                        any = true
                    }
                    line.startsWith("VmRSS:") -> {
                        rss = line.removePrefix("VmRSS:").trim().substringBefore(' ').toLongOrNull()
                        any = true
                    }
                    line.startsWith("VmHWM:") -> {
                        hwm = line.removePrefix("VmHWM:").trim().substringBefore(' ').toLongOrNull()
                        any = true
                    }
                }
            }
            if (any) ProcStatus(ppid, rss, hwm) else null
        }.getOrNull()
    }
}
