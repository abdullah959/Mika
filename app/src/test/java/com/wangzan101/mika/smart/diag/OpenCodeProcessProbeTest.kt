package com.wangzan101.mika.smart.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Regression tests for the RAM / leftover probe:
 * - procfs reports `st_size = 0` for `/proc/<pid>/cmdline`, yet the file is readable (the old
 *   `File.length() == 0` guard made every scan "unavailable");
 * - descendants (tool shells/helpers) follow PPid into the measured tree;
 * - an unreadable scan stays unavailable so "clean" is never claimed falsely.
 */
class OpenCodeProcessProbeTest {
    private fun pid(
        root: File,
        id: String,
        cmdline: ByteArray? = null,
        comm: String? = null,
        ppid: Int? = null,
        rssKb: Long? = null,
        hwmKb: Long? = null,
    ) {
        val dir = File(root, id).apply { mkdirs() }
        if (cmdline != null) File(dir, "cmdline").writeBytes(cmdline)
        if (comm != null) File(dir, "comm").writeText(comm)
        val status = buildString {
            if (ppid != null) appendLine("PPid:\t$ppid")
            if (rssKb != null) appendLine("VmRSS:\t$rssKb kB")
            if (hwmKb != null) appendLine("VmHWM:\t$hwmKb kB")
        }
        if (status.isNotEmpty()) File(dir, "status").writeText(status)
    }

    @Test fun findsOpenCodeAndDescendantsThroughFakeProc() {
        val root = Files.createTempDirectory("fake-proc").toFile()
        try {
            pid(root, "100", "/opt/nusa/opencode/opencode\u0000acp\u0000".toByteArray(), ppid = 50, rssKb = 1000, hwmKb = 2000)
            pid(root, "101", "/bin/sh\u0000-c\u0000sleep 1\u0000".toByteArray(), ppid = 100, rssKb = 300, hwmKb = 400)
            pid(root, "102", "com.other.app\u0000".toByteArray(), ppid = 1, rssKb = 900, hwmKb = 900)
            val snap = OpenCodeProcessProbe.snapshot(root)
            assertTrue(snap.describe(), snap.available)
            assertEquals(listOf(100L, 101L), snap.entries.map { it.pid })
            assertEquals(1000L, snap.openCodeRssKb)
            assertEquals(1300L, snap.treeRssKb)
            assertEquals(2000L, snap.openCodeHwmKb)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun findsOpenCodeByCommWhenCmdlineIsUnreadable() {
        val root = Files.createTempDirectory("fake-proc-comm").toFile()
        try {
            pid(root, "50", ByteArray(0), comm = "app_process", ppid = 1, rssKb = 100)
            pid(root, "200", comm = "opencode", ppid = 50, rssKb = 2048, hwmKb = 4096)
            val snap = OpenCodeProcessProbe.snapshot(root)
            assertTrue(snap.describe(), snap.available)
            assertEquals(listOf(200L), snap.entries.map { it.pid })
            assertEquals(2048L, snap.openCodeRssKb)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun noReadableEntriesStaysUnavailable() {
        val root = Files.createTempDirectory("fake-proc-empty").toFile()
        try {
            File(root, "1").mkdirs()
            val snap = OpenCodeProcessProbe.snapshot(root)
            assertFalse("empty fake proc must not claim availability", snap.available)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun realProcRootIsReadableOnLinuxJvm() {
        // Also catches the procfs st_size=0 bug: the old length check made this unavailable.
        val snap = OpenCodeProcessProbe.snapshot(File("/proc"))
        assertTrue("real /proc should yield readable entries: ${snap.describe()}", snap.available)
    }
}
