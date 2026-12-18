package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.core.workspace.SandboxTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OpenCodeProcRunnerTest {
    private val dirs = SandboxDirs(File("/data/m/files/sandbox"), File("/data/m/cache/proot-tmp"), File("/data/app/lib/arm64"), JVM_GATE, SandboxTree())
    private val ws = File("/data/m/files/sandbox/work/c-conv1")
    private val runtime = File("/data/m/files/opencode/runtime/2.6.3")
    private val config = File("/data/m/files/opencode/config")
    private val data = File("/data/m/files/opencode/data")
    private val cache = File("/data/m/files/opencode/cache")

    private fun List<String>.hasPair(a: String, b: String) = indices.any { it + 1 < size && this[it] == a && this[it + 1] == b }

    @Test fun openCodeArgvBindsOnlyJailAndHasNoDefaultTimeout() {
        val argv = ProcRunner.openCodeArgv(
            dirs, ws, runtime, config, data, cache, cwd = "sub", timeoutSec = 0, network = true,
            command = listOf("/opt/nusa/opencode/opencode", "acp"),
            devices = emptyList(), maxFileMb = 4096,
        )
        assertEquals("/data/app/lib/arm64/libmikarun.so", argv[0])
        assertFalse("OpenCode ACP must not inherit the 1-hour launcher timeout", argv.contains("--timeout"))
        assertTrue(argv.hasPair("--net", "on"))
        assertTrue(argv.hasPair("-r", "/data/m/files/sandbox/rootfs"))
        assertTrue(argv.hasPair("-b", "$ws:/workspace"))
        assertTrue(argv.hasPair("-b", "$runtime:/opt/nusa/opencode"))
        assertTrue(argv.hasPair("-b", "$config:/root/.config/opencode"))
        assertTrue(argv.hasPair("-b", "$data:/root/.local/share/opencode"))
        assertTrue(argv.hasPair("-b", "$cache:/root/.cache/opencode"))
        // PROTOTYPE ONLY: host /proc is bound for the prototype Gate test (Bun path resolution).
        // Release blocker: replace with a minimal synthetic /proc allowlist before release/merge.
        assertTrue(argv.hasPair("-b", "/proc"))
        assertTrue(argv.hasPair("-w", "/workspace/sub"))
        assertEquals(listOf("/opt/nusa/opencode/opencode", "acp"), argv.takeLast(2))

        // Narrow jail audit: no home, skills, mcp-cache, /sys, fake proc stand-ins, /sdcard, or other app data binds.
        val all = argv.joinToString("\n")
        for (forbidden in listOf(
            "/data/m/files/sandbox/home", "/data/m/files/sandbox/skills", "/data/m/files/sandbox/mcp-cache",
            "/sdcard", "/storage", "/data/data", "/data/user", "MIKA_TOKEN", "MIKA_BRIDGE",
            "/sys", "/data/m/files/sandbox/proc",
        )) {
            assertFalse("unexpected bind/leak: $forbidden", all.contains(forbidden))
        }
        // Exactly the five guest data binds (workspace, runtime, config, data, cache) plus /proc.
        assertEquals(6, argv.indices.count { argv[it] == "-b" })
    }

    @Test fun openCodeArgvSupportsExplicitLongTimeoutAndNoNetwork() {
        val argv = ProcRunner.openCodeArgv(
            dirs, ws, runtime, config, data, cache, timeoutSec = 21_600, network = false,
            command = listOf("/opt/nusa/opencode/opencode", "--version"), devices = emptyList(),
        )
        assertTrue("configurable 6-hour timeout", argv.hasPair("--timeout", "21600"))
        assertTrue(argv.hasPair("--net", "off"))
        assertFalse(argv.hasPair("-b", "/data/m/files/sandbox/home:/root"))
    }

    @Test fun openCodeEnvIsMinimalWithXdgProxyAndExplicitSecretsOnly() {
        val secret = "test-secret-value-123"
        val env = ProcRunner.openCodeEnv(
            dirs,
            proxy = "http://u:pw@10.0.0.2:8080",
            extra = mapOf("NUSA_OC_CUSTOM_API_KEY" to secret),
        )
        assertEquals("/root", env["HOME"])
        assertEquals("/root/.config", env["XDG_CONFIG_HOME"])
        assertEquals("/root/.local/share", env["XDG_DATA_HOME"])
        assertEquals("/root/.cache", env["XDG_CACHE_HOME"])
        assertEquals("http://u:pw@10.0.0.2:8080", env["HTTPS_PROXY"])
        assertEquals(ProcRunner.NO_PROXY, env["NO_PROXY"])
        assertEquals(secret, env["NUSA_OC_CUSTOM_API_KEY"])
        assertTrue(env.keys.none { it == "MIKA_BRIDGE" || it == "MIKA_TOKEN" || it == "MIKA_CONVERSATION" || it.startsWith("ANDROID_") || it == "LD_PRELOAD" })

        val noProxy = ProcRunner.openCodeEnv(dirs)
        assertTrue(noProxy.keys.none { it.lowercase().endsWith("_proxy") })
        assertTrue(noProxy.keys.none { it == "NUSA_OC_CUSTOM_API_KEY" })
    }

    @Test fun secretGoesToEnvNotArgv() {
        val secret = "secret-should-not-appear-in-argv"
        val argv = ProcRunner.openCodeArgv(
            dirs, ws, runtime, config, data, cache, network = true,
            command = listOf("/opt/nusa/opencode/opencode", "acp"), devices = emptyList(),
        )
        assertFalse(argv.joinToString(" ").contains(secret))
        val env = ProcRunner.openCodeEnv(dirs, extra = mapOf("NUSA_OC_CUSTOM_API_KEY" to secret))
        assertEquals(secret, env["NUSA_OC_CUSTOM_API_KEY"])
    }
}
