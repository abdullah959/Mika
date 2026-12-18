package com.wangzan101.mika.smart.runtime

import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.TimeUnit

class OpenCodeRuntimeInstallerTest {
    @get:Rule val timeout: Timeout = Timeout.seconds(30)

    private val license = "MIT License\n\nCopyright (c) 2025 opencode\n".toByteArray()
    // Test HTTP client with an overall call timeout so a stuck MockWebServer exchange fails fast instead of hanging CI.
    private val testHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun installer(
        dirs: OpenCodeDirs,
        spec: OpenCodeRuntimeSpec,
        networkAllowed: Boolean = true,
        freeBytes: Long = 2L shl 30,
        move: (File, File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE) },
    ) = OpenCodeRuntimeInstaller(
        dirs = dirs,
        spec = spec,
        http = { testHttp },
        licenseBytes = { license },
        abis = { listOf("arm64-v8a") },
        networkAllowed = { networkAllowed },
        freeBytes = { freeBytes },
        clock = { 1_700_000_000_000L },
        move = move,
    )

    @Test fun installDownloadsVerifiesExtractsAtomicallyAndSecondCallSkipsDownload() = runBlocking {
        val tmp = Files.createTempDirectory("oc-install").toFile()
        val server = MockWebServer()
        try {
            server.start()
            val (spec, archive, binary) = OpenCodeTestSupport.fakeRuntime(url = server.url("/fake-opencode.tar.gz").toString())
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(archive)))
            val dirs = OpenCodeDirs(File(tmp, "opencode"))
            val inst = installer(dirs, spec)
            val progress = mutableListOf<OpenCodeInstallProgress>()
            val out = inst.install { progress += it }
            assertFalse(out.alreadyInstalled)
            assertEquals(spec.version, out.state.installedVersion)
            assertEquals(spec.sha256, out.state.installedSha256)
            assertEquals(1_700_000_000_000L, out.state.installedAtMs)
            assertEquals(spec.archiveBytes, out.archiveBytes)
            assertEquals(binary.size.toLong(), out.verification.binaryBytes)
            assertEquals(OpenCodeRuntimeLock.ELF_INTERPRETER, out.verification.elfInterpreter)
            assertTrue(out.verification.ok)
            assertTrue(out.verification.describe().contains("verified"))
            assertTrue(progress.any { it.phase == OpenCodeInstallProgress.Phase.DOWNLOADING })
            assertTrue(progress.any { it.phase == OpenCodeInstallProgress.Phase.EXTRACTING })
            assertEquals(OpenCodeInstallProgress.Phase.DONE, progress.last().phase)

            val installedBinary = dirs.binary(spec.version)
            assertTrue(installedBinary.readBytes().contentEquals(binary))
            assertEquals(license.toList(), File(dirs.runtimeDir(spec.version), "LICENSE").readBytes().toList())
            val perms = Files.getPosixFilePermissions(installedBinary.toPath())
            assertFalse(perms.contains(PosixFilePermission.OWNER_WRITE))
            assertFalse(Files.getPosixFilePermissions(dirs.runtimeDir(spec.version).toPath()).contains(PosixFilePermission.OWNER_WRITE))
            assertTrue(dirs.downloads.listFiles().orEmpty().isEmpty())
            assertFalse(File(dirs.runtime, "${spec.version}.new").exists())

            val saved = OpenCodeRuntimeState.parse(dirs.stateFile.readText())
            assertNotNull(saved)
            assertEquals(spec.version, saved!!.installedVersion)
            assertEquals(spec.sha256, saved.installedSha256)
            assertEquals(OpenCodeRuntimeLock.ELF_INTERPRETER, saved.elfInterpreter)

            // Explicit tap again: verified runtime is reused, no extra network request.
            val again = inst.install()
            assertTrue(again.alreadyInstalled)
            assertEquals(1, server.requestCount)
            assertEquals(1, progress.count { it.phase == OpenCodeInstallProgress.Phase.DONE })
            assertTrue(again.verification.ok)
        } finally {
            server.shutdown()
            OpenCodeArchive.deleteTree(File(tmp, "opencode"))
            tmp.deleteRecursively()
        }
    }

    @Test fun shaMismatchRejectsDeletesDownloadAndRecordsFailure() = runBlocking {
        val tmp = Files.createTempDirectory("oc-bad-sha").toFile()
        val server = MockWebServer()
        try {
            server.start()
            val (base, archive, _) = OpenCodeTestSupport.fakeRuntime(url = server.url("/fake.tar.gz").toString())
            val spec = base.copy(sha256 = "0".repeat(64))
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(archive)))
            val dirs = OpenCodeDirs(File(tmp, "opencode"))
            val inst = installer(dirs, spec)
            try {
                inst.install()
                fail("bad SHA was accepted")
            } catch (e: OpenCodeInstallException) {
                assertTrue(e.message!!, e.message!!.contains("SHA-256 mismatch"))
            }
            assertFalse(dirs.runtimeDir(spec.version).exists())
            assertEquals(emptyList<File>(), dirs.downloads.listFiles().orEmpty().filter { it.name.endsWith(".part") })
            assertTrue(File(dirs.runtime, "${spec.version}.new").let { !it.exists() })
            assertTrue(inst.state().lastError.orEmpty().contains("SHA-256 mismatch"))
            assertFalse(inst.verifyInstalled().ok)
        } finally {
            server.shutdown()
            OpenCodeArchive.deleteTree(File(tmp, "opencode"))
            tmp.deleteRecursively()
        }
    }

    @Test fun pathTraversalArchiveIsRejectedWithoutWritingOutsideDestination() = runBlocking {
        val tmp = Files.createTempDirectory("oc-bad-archive").toFile()
        val server = MockWebServer()
        try {
            server.start()
            val evil = OpenCodeTestSupport.tarGz(listOf(OpenCodeTestSupport.EntrySpec("../escaped.txt", bytes = "evil".toByteArray())))
            val (spec, _, _) = OpenCodeTestSupport.fakeRuntime(
                url = server.url("/evil.tar.gz").toString(),
                archiveOverride = evil,
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(evil)))
            val dirs = OpenCodeDirs(File(tmp, "opencode"))
            val inst = installer(dirs, spec)
            try {
                inst.install()
                fail("unsafe archive was accepted")
            } catch (e: OpenCodeInstallException) {
                assertTrue(e.message!!, e.message!!.contains("Could not unpack OpenCode archive"))
            }
            assertFalse(File(tmp, "escaped.txt").exists())
            assertFalse(File(dirs.root, "escaped.txt").exists())
            assertFalse(dirs.runtimeDir(spec.version).exists())
            assertEquals(emptyList<File>(), dirs.downloads.listFiles().orEmpty().filter { it.name.endsWith(".part") })
            assertTrue(File(dirs.runtime, "${spec.version}.new").let { !it.exists() })
            assertTrue(inst.state().lastError.orEmpty().contains("escapes destination"))
        } finally {
            server.shutdown()
            OpenCodeArchive.deleteTree(File(tmp, "opencode"))
            tmp.deleteRecursively()
        }
    }

    @Test fun failedSwapRollsBackPreviousRuntimeDirectory() = runBlocking {
        val tmp = Files.createTempDirectory("oc-rollback").toFile()
        val server = MockWebServer()
        try {
            server.start()
            val (spec, archive, _) = OpenCodeTestSupport.fakeRuntime(url = server.url("/fake.tar.gz").toString())
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(archive)))
            val dirs = OpenCodeDirs(File(tmp, "opencode"))
            val target = dirs.runtimeDir(spec.version)
            target.mkdirs()
            File(target, "old.txt").writeText("old runtime")
            var moves = 0
            val inst = installer(dirs, spec) { from, to ->
                moves++
                if (moves == 2) throw IOException("simulated atomic swap failure")
                Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
            try {
                inst.install()
                fail("swap failure was not surfaced")
            } catch (e: OpenCodeInstallException) {
                assertTrue(e.message!!, e.message!!.contains("Could not move runtime into place"))
            }
            assertTrue("old runtime must be restored", File(target, "old.txt").isFile)
            assertEquals("old runtime", File(target, "old.txt").readText())
            assertFalse(File(dirs.runtime, "${spec.version}.new").exists())
            assertFalse(File(dirs.runtime, "${spec.version}.old").exists())
            assertTrue(inst.state().lastError.orEmpty().contains("Could not move runtime into place"))
            assertFalse(File(dirs.runtimeDir(spec.version), "opencode").exists())
        } finally {
            server.shutdown()
            OpenCodeArchive.deleteTree(File(tmp, "opencode"))
            tmp.deleteRecursively()
        }
    }

    @Test fun networkOffAndInsufficientStorageFailBeforeAnyRequest() = runBlocking {
        val tmp = Files.createTempDirectory("oc-precheck").toFile()
        val dirs = OpenCodeDirs(File(tmp, "opencode"))
        val (spec, _, _) = OpenCodeTestSupport.fakeRuntime()
        try {
            try {
                installer(dirs, spec, networkAllowed = false).install()
                fail("network off was accepted")
            } catch (e: OpenCodeInstallException) {
                assertTrue(e.message!!.contains("Network access is disabled"))
            }
            try {
                installer(dirs, spec, freeBytes = 0L).install()
                fail("low storage was accepted")
            } catch (e: OpenCodeInstallException) {
                assertTrue(e.message!!, e.message!!.contains("Not enough free storage"))
            }
            assertFalse(dirs.runtimeDir(spec.version).exists())
        } finally {
            OpenCodeArchive.deleteTree(File(tmp, "opencode"))
            tmp.deleteRecursively()
        }
    }

    @Test fun removeKeepsDataAndConfigUnlessChosenOtherwiseAndReportsSizes() = runBlocking {
        val tmp = Files.createTempDirectory("oc-remove").toFile()
        val server = MockWebServer()
        try {
            server.start()
            val (spec, archive, _) = OpenCodeTestSupport.fakeRuntime(url = server.url("/fake.tar.gz").toString())
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(archive)))
            val dirs = OpenCodeDirs(File(tmp, "opencode"))
            val inst = installer(dirs, spec)
            inst.install()
            val dataFile = File(dirs.data, "sessions/db.bin").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(1234)) }
            val configFile = File(dirs.config, "opencode.json").apply { writeText("{\"update\":\"disable\"}") }
            File(dirs.cache, "cache.bin").apply { writeBytes(ByteArray(77)) }
            dirs.customProviderFile.writeText("encrypted")
            val kept = inst.remove(deleteData = false)
            assertTrue(kept.keptData)
            assertTrue(kept.before.runtimeBytes > 0)
            assertTrue(kept.before.dataBytes >= 1234)
            assertTrue(kept.after.dataBytes >= 1234)
            assertEquals(0L, kept.after.runtimeBytes)
            assertEquals(0L, kept.after.cacheBytes)
            assertTrue(dataFile.isFile)
            assertTrue(configFile.isFile)
            assertFalse(dirs.binary(spec.version).exists())
            assertFalse(inst.state().installed)
            assertNull(inst.verifyInstalled().actualBinarySha256)

            dirs.customProviderFile.writeText("encrypted")
            val removed = inst.remove(deleteData = true)
            assertFalse(removed.keptData)
            assertFalse(dataFile.exists())
            assertFalse(configFile.exists())
            assertFalse(dirs.customProviderFile.exists())
            assertEquals(0L, removed.after.dataBytes)
            assertEquals(0L, removed.after.configBytes)
        } finally {
            server.shutdown()
            OpenCodeArchive.deleteTree(File(tmp, "opencode"))
            tmp.deleteRecursively()
        }
    }

    @Test fun corruptInstalledRuntimeFailsVerificationAndIsReported() = runBlocking {
        val tmp = Files.createTempDirectory("oc-corrupt").toFile()
        val dirs = OpenCodeDirs(File(tmp, "opencode"))
        try {
            val spec = OpenCodeTestSupport.fakeRuntime().first
            val dir = dirs.runtimeDir(spec.version)
            dir.mkdirs()
            File(dir, "opencode").apply { writeBytes(ByteArray(10)); setExecutable(true) }
            val inst = installer(dirs, spec)
            val v = inst.verifyInstalled(spec.version)
            assertFalse(v.ok)
            assertTrue(v.reason!!, v.reason!!.contains("binary size"))
        } finally {
            OpenCodeArchive.deleteTree(File(tmp, "opencode"))
            tmp.deleteRecursively()
        }
    }

    private fun assertNull(value: Any?) = assertTrue("expected null but was $value", value == null)
}
