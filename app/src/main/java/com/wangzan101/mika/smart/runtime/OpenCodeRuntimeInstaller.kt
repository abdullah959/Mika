package com.wangzan101.mika.smart.runtime

import android.content.Context
import android.os.Build
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class OpenCodeInstallException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class OpenCodeInstallProgress(
    val phase: Phase,
    val bytes: Long = 0L,
    val total: Long = 0L,
) {
    enum class Phase { CHECKING, DOWNLOADING, VERIFYING, EXTRACTING, COMMITTING, DONE }
    val percent: Int get() = if (phase == Phase.DOWNLOADING && total > 0) ((bytes * 100L) / total).coerceIn(0L, 100L).toInt() else 0
}

data class OpenCodeInstallOutcome(
    val alreadyInstalled: Boolean,
    val state: OpenCodeRuntimeState,
    val verification: OpenCodeVerifyResult,
    val archiveBytes: Long,
    val extractedBytes: Long,
    val runtimeBytes: Long,
)

data class OpenCodeRemoval(
    val before: OpenCodeSizes,
    val after: OpenCodeSizes,
    val keptData: Boolean,
)

/**
 * Downloads, verifies, extracts and atomically swaps the pinned OpenCode runtime.
 *
 * The runtime is never downloaded automatically: only an explicit UI action calls [install].
 * All host directories are under `files/opencode/` and are independent of the Alpine rootfs.
 */
class OpenCodeRuntimeInstaller(
    private val dirs: OpenCodeDirs,
    private val spec: OpenCodeRuntimeSpec = OpenCodeRuntimeLock.SPEC,
    private val http: () -> OkHttpClient = { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build() },
    private val licenseBytes: () -> ByteArray? = { null },
    private val abis: () -> List<String> = { emptyList() },
    private val networkAllowed: () -> Boolean = { true },
    private val freeBytes: () -> Long = { dirs.root.parentFile?.usableSpace ?: dirs.root.usableSpace },
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Injectable for tests; default is an atomic same-filesystem rename. */
    private val move: (File, File) -> Unit = { from, to ->
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    },
) {
    private val stagingDir get() = File(dirs.runtime, "${spec.version}.new")
    private val backupDir get() = File(dirs.runtime, "${spec.version}.old")
    private val targetDir get() = dirs.runtimeDir(spec.version)
    private val partFile get() = File(dirs.downloads, "${spec.asset}.part")

    fun state(): OpenCodeRuntimeState =
        if (dirs.stateFile.isFile) OpenCodeRuntimeState.parse(dirs.stateFile.readText()).orEmpty() else OpenCodeRuntimeState()

    private fun OpenCodeRuntimeState?.orEmpty(): OpenCodeRuntimeState = this ?: OpenCodeRuntimeState()

    private fun writeState(state: OpenCodeRuntimeState) {
        dirs.root.mkdirs()
        AtomicFiles.write(dirs.stateFile, state.toJson().toString(), durable = true)
    }

    /** Verifies the extracted binary on disk against the pinned lock (size, SHA-256, ELF interpreter). */
    fun verifyInstalled(version: String = spec.version): OpenCodeVerifyResult {
        val dir = dirs.runtimeDir(version)
        val binary = File(dir, spec.binaryName)
        val extracted = OpenCodeDirs.treeBytes(dir)
        val isRegular = Files.isRegularFile(binary.toPath(), LinkOption.NOFOLLOW_LINKS)
        if (!isRegular) {
            return OpenCodeVerifyResult(
                ok = false, version = version, binaryExists = false, expectedBinaryBytes = spec.unpackedBinaryBytes,
                expectedBinarySha256 = spec.binarySha256, expectedArchiveSha256 = spec.sha256,
                expectedElfInterpreter = spec.elfInterpreter, extractedBytes = extracted,
                reason = "runtime binary is missing; install it first",
            )
        }
        val size = binary.length()
        val sha = sha256Hex(binary)
        val elf = OpenCodeElf.interpreter(binary)
        val reason = when {
            size != spec.unpackedBinaryBytes -> "binary size $size does not match pinned ${spec.unpackedBinaryBytes} bytes"
            sha != spec.binarySha256 -> "binary SHA-256 $sha does not match pinned ${spec.binarySha256}"
            elf == null -> "not an AArch64 ELF64 executable"
            elf != spec.elfInterpreter -> "unexpected ELF interpreter $elf (expected ${spec.elfInterpreter})"
            else -> null
        }
        return OpenCodeVerifyResult(
            ok = reason == null,
            version = version,
            binaryExists = true,
            binaryBytes = size,
            expectedBinaryBytes = spec.unpackedBinaryBytes,
            actualBinarySha256 = sha,
            expectedBinarySha256 = spec.binarySha256,
            expectedArchiveSha256 = spec.sha256,
            elfInterpreter = elf,
            expectedElfInterpreter = spec.elfInterpreter,
            extractedBytes = extracted,
            reason = reason,
        )
    }

    /**
     * Installs the pinned runtime if needed. If the pinned runtime is already installed and verified,
     * returns without downloading. On any failure the previous runtime and data/config stay untouched.
     */
    suspend fun install(onProgress: (OpenCodeInstallProgress) -> Unit = {}): OpenCodeInstallOutcome {
        onProgress(OpenCodeInstallProgress(OpenCodeInstallProgress.Phase.CHECKING))
        if ("arm64-v8a" !in abis()) {
            val seen = abis().joinToString().ifEmpty { "unknown" }
            val msg = "Unsupported ABI ($seen): the pinned OpenCode runtime needs arm64-v8a."
            failState(msg)
            throw OpenCodeInstallException(msg)
        }
        if (!networkAllowed()) {
            val msg = "Network access is disabled for Nusa's sandbox. Enable it in Settings › Sandbox network and try again."
            failState(msg)
            throw OpenCodeInstallException(msg)
        }
        dirs.ensureWritableDirs()
        val current = state()
        val existing = verifyInstalled(spec.version)
        if (existing.ok) {
            val updated = if (current.installedVersion == spec.version && current.installedSha256 == spec.sha256) current.copy(lastError = null)
            else OpenCodeRuntimeState(
                installedVersion = spec.version,
                installedSha256 = spec.sha256,
                installedAtMs = clock(),
                previousVersion = current.installedVersion?.takeIf { it != spec.version } ?: current.previousVersion,
                archiveBytes = spec.archiveBytes,
                extractedBytes = existing.extractedBytes,
                elfInterpreter = existing.elfInterpreter,
                lastError = null,
            )
            writeState(updated)
            val verification = verifyInstalled(spec.version)
            onProgress(OpenCodeInstallProgress(OpenCodeInstallProgress.Phase.DONE))
            return OpenCodeInstallOutcome(
                alreadyInstalled = true, state = updated, verification = verification,
                archiveBytes = updated.archiveBytes ?: spec.archiveBytes, extractedBytes = updated.extractedBytes ?: verification.extractedBytes,
                runtimeBytes = OpenCodeDirs.treeBytes(dirs.runtime),
            )
        }

        val need = spec.archiveBytes + spec.unpackedBinaryBytes + (16L shl 20)
        val free = freeBytes()
        if (free < need) {
            val msg = "Not enough free storage for OpenCode: need ${formatBytes(need)}, have ${formatBytes(free)}. " +
                "Download ${formatBytes(spec.archiveBytes)} + extracted ${formatBytes(spec.unpackedBinaryBytes)}."
            failState(msg)
            throw OpenCodeInstallException(msg)
        }

        var partKept = false
        try {
            onProgress(OpenCodeInstallProgress(OpenCodeInstallProgress.Phase.DOWNLOADING, 0L, spec.archiveBytes))
            download(partFile) { bytes -> onProgress(OpenCodeInstallProgress(OpenCodeInstallProgress.Phase.DOWNLOADING, bytes, spec.archiveBytes)) }

            onProgress(OpenCodeInstallProgress(OpenCodeInstallProgress.Phase.VERIFYING, spec.archiveBytes, spec.archiveBytes))
            verifyArchive(partFile)

            onProgress(OpenCodeInstallProgress(OpenCodeInstallProgress.Phase.EXTRACTING, spec.archiveBytes, spec.archiveBytes))
            OpenCodeArchive.deleteTree(stagingDir)
            OpenCodeArchive.deleteTree(backupDir)
            val extractedFiles = try {
                OpenCodeArchive.extractTarGz(partFile, stagingDir, spec.maxExtractBytes, spec.maxEntries)
            } catch (e: Exception) {
                OpenCodeArchive.deleteTree(stagingDir)
                throw OpenCodeInstallException("Could not unpack OpenCode archive: ${e.message ?: e.javaClass.simpleName}", e)
            }
            val stagingVerify = verifyStagedIn(stagingDir)
            writeLicenseAndModes(stagingDir)
            val extractedBytes = OpenCodeDirs.treeBytes(stagingDir)
            val finalVerify = stagingVerify.copy(extractedBytes = extractedBytes)
            if (!finalVerify.ok) throw OpenCodeInstallException("Extracted runtime failed verification: ${finalVerify.reason}")

            onProgress(OpenCodeInstallProgress(OpenCodeInstallProgress.Phase.COMMITTING, spec.archiveBytes, spec.archiveBytes))
            val previousVersion = current.installedVersion?.takeIf { it != spec.version } ?: current.previousVersion
            val newState = OpenCodeRuntimeState(
                installedVersion = spec.version,
                installedSha256 = spec.sha256,
                installedAtMs = clock(),
                previousVersion = previousVersion,
                archiveBytes = spec.archiveBytes,
                extractedBytes = extractedBytes,
                elfInterpreter = finalVerify.elfInterpreter,
                lastError = null,
            )
            // Swap only after hash + ELF verification succeeded. The old same-version directory is
            // restored if the atomic replace fails; a different previous version dir stays in runtime/.
            swapIntoPlace()
            writeState(newState)
            partKept = true
            val verified = verifyInstalled(spec.version)
            if (!verified.ok) throw OpenCodeInstallException("Runtime verification failed after install: ${verified.reason}")
            onProgress(OpenCodeInstallProgress(OpenCodeInstallProgress.Phase.DONE))
            return OpenCodeInstallOutcome(
                alreadyInstalled = false, state = newState, verification = verified,
                archiveBytes = spec.archiveBytes, extractedBytes = extractedBytes,
                runtimeBytes = OpenCodeDirs.treeBytes(dirs.runtime),
            )
        } catch (e: CancellationException) {
            OpenCodeArchive.deleteTree(stagingDir)
            openCodeRunCatching { partFile.delete() }
            throw e
        } catch (e: Exception) {
            OpenCodeArchive.deleteTree(stagingDir)
            // Corrupt or unverified downloads are always deleted.
            if (!partKept) openCodeRunCatching { partFile.delete() }
            val msg = e.message ?: e.javaClass.simpleName
            failState(msg)
            throw if (e is OpenCodeInstallException) e else OpenCodeInstallException(msg, e)
        } finally {
            if (partKept) openCodeRunCatching { partFile.delete() }
        }
    }

    private suspend fun download(part: File, onProgress: (Long) -> Unit) {
        val client = http()
        val request = Request.Builder()
            .url(spec.url)
            .header("User-Agent", "Nusa-OpenCode-Installer/${OpenCodeRuntimeLock.VERSION}")
            .get()
            .build()
        val call = client.newCall(request)
        val job = currentCoroutineContext()[Job]
        val cancellation = job?.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
        try {
            withContext(Dispatchers.IO) {
                try {
                    Files.deleteIfExists(part.toPath())
                } catch (_: IOException) {
                }
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw OpenCodeInstallException("Download failed: HTTP ${response.code} ${response.message}")
                    }
                    val body = response.body ?: throw OpenCodeInstallException("Download failed: empty response body")
                    val announced = body.contentLength()
                    if (announced >= 0 && announced != spec.archiveBytes) {
                        throw OpenCodeInstallException("Download size ${announced} bytes does not match pinned ${spec.archiveBytes} bytes")
                    }
                    part.parentFile?.mkdirs()
                    var total = 0L
                    var lastReport = 0L
                    FileOutputStream(part).use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                if (n == 0) continue
                                total += n
                                if (total > spec.archiveBytes) {
                                    throw OpenCodeInstallException("Download exceeded pinned size ${spec.archiveBytes} bytes")
                                }
                                out.write(buf, 0, n)
                                val now = System.nanoTime()
                                if (total == spec.archiveBytes || now - lastReport >= 100_000_000L) {
                                    lastReport = now
                                    onProgress(total)
                                }
                            }
                        }
                        out.fd.sync()
                    }
                    if (total != spec.archiveBytes) {
                        throw OpenCodeInstallException("Downloaded $total bytes, expected ${spec.archiveBytes} bytes")
                    }
                }
            }
        } catch (e: CancellationException) {
            call.cancel()
            openCodeRunCatching { part.delete() }
            throw e
        } catch (e: OpenCodeInstallException) {
            call.cancel()
            openCodeRunCatching { part.delete() }
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            call.cancel()
            openCodeRunCatching { part.delete() }
            throw OpenCodeInstallException("Download failed: ${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            cancellation?.dispose()
        }
    }

    private fun verifyArchive(file: File) {
        val size = file.length()
        if (size != spec.archiveBytes) {
            openCodeRunCatching { file.delete() }
            throw OpenCodeInstallException("Archive size mismatch: downloaded $size bytes, pinned ${spec.archiveBytes} bytes; corrupt download deleted")
        }
        val actual = sha256Hex(file)
        if (!actual.equals(spec.sha256, ignoreCase = true)) {
            openCodeRunCatching { file.delete() }
            throw OpenCodeInstallException("Archive SHA-256 mismatch: expected ${spec.sha256}, got $actual; corrupt download deleted")
        }
    }

    private fun verifyStagedIn(staging: File): OpenCodeVerifyResult {
        val binary = File(staging, spec.binaryName)
        if (!Files.isRegularFile(binary.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            return OpenCodeVerifyResult(ok = false, binaryExists = false, expectedBinarySha256 = spec.binarySha256,
                expectedArchiveSha256 = spec.sha256, expectedElfInterpreter = spec.elfInterpreter,
                reason = "archive did not contain a regular file named ${spec.binaryName}")
        }
        val size = binary.length()
        val sha = sha256Hex(binary)
        val elf = OpenCodeElf.interpreter(binary)
        val reason = when {
            size != spec.unpackedBinaryBytes -> "extracted binary is $size bytes, expected ${spec.unpackedBinaryBytes} bytes"
            sha != spec.binarySha256 -> "extracted binary SHA-256 $sha does not match pinned ${spec.binarySha256}"
            elf == null -> "extracted binary is not an AArch64 ELF64 executable"
            elf != spec.elfInterpreter -> "extracted binary ELF interpreter is $elf, expected ${spec.elfInterpreter}"
            else -> null
        }
        return OpenCodeVerifyResult(
            ok = reason == null, version = spec.version, binaryExists = true,
            binaryBytes = size, expectedBinaryBytes = spec.unpackedBinaryBytes,
            actualBinarySha256 = sha, expectedBinarySha256 = spec.binarySha256,
            expectedArchiveSha256 = spec.sha256, elfInterpreter = elf,
            expectedElfInterpreter = spec.elfInterpreter, reason = reason,
        )
    }

    private fun writeLicenseAndModes(staging: File) {
        val licence = licenseBytes()
        if (licence == null || licence.isEmpty()) throw OpenCodeInstallException("OpenCode LICENSE asset is missing")
        val binary = File(staging, spec.binaryName)
        if (!Files.isRegularFile(binary.toPath(), LinkOption.NOFOLLOW_LINKS)) throw OpenCodeInstallException("OpenCode binary is missing after extract")
        Files.write(File(staging, OpenCodeRuntimeLock.LICENSE_FILE).toPath(), licence, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, java.nio.file.StandardOpenOption.WRITE)
        setReadOnlyTree(staging, binary)
    }

    /** Runtime directory is 0555; binary 0555, license 0444, so guest/PROOT cannot modify it. */
    private fun setReadOnlyTree(root: File, binary: File) {
        val binaryPath = binary.toPath().toAbsolutePath().normalize()
        Files.walkFileTree(root.toPath(), object : java.nio.file.SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                val perms = if (file.toAbsolutePath().normalize() == binaryPath) {
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_EXECUTE)
                } else {
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.GROUP_READ, PosixFilePermission.OTHERS_READ)
                }
                Files.setPosixFilePermissions(file, perms)
                return java.nio.file.FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): java.nio.file.FileVisitResult {
                Files.setPosixFilePermissions(dir, setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_EXECUTE))
                return java.nio.file.FileVisitResult.CONTINUE
            }
        })
    }

    private fun swapIntoPlace() {
        dirs.runtime.mkdirs()
        var backedUp = false
        if (Files.exists(targetDir.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            OpenCodeArchive.deleteTree(backupDir)
            move(targetDir, backupDir)
            backedUp = true
        }
        try {
            move(stagingDir, targetDir)
        } catch (e: Throwable) {
            if (backedUp) {
                runCatching {
                    OpenCodeArchive.deleteTree(targetDir)
                    move(backupDir, targetDir)
                }
            }
            throw OpenCodeInstallException("Could not move runtime into place: ${e.message ?: e.javaClass.simpleName}", e)
        }
        if (backedUp) OpenCodeArchive.deleteTree(backupDir)
    }

    private fun failState(message: String) {
        runCatching { writeState(state().copy(lastError = message)) }
    }

    /**
     * Removes runtime, cache and downloads. Keeps OpenCode data and config unless [deleteData] is true.
     * Returns measured sizes before/after so the UI can show both.
     */
    suspend fun remove(deleteData: Boolean = false): OpenCodeRemoval = withContext(Dispatchers.IO) {
        val before = dirs.sizes()
        val old = state()
        OpenCodeArchive.deleteTree(dirs.runtime)
        OpenCodeArchive.deleteTree(dirs.cache)
        OpenCodeArchive.deleteTree(dirs.downloads)
        if (deleteData) {
            OpenCodeArchive.deleteTree(dirs.data)
            OpenCodeArchive.deleteTree(dirs.config)
            openCodeRunCatching { dirs.customProviderFile.delete() }
        }
        writeState(OpenCodeRuntimeState(previousVersion = if (deleteData) null else old.installedVersion))
        OpenCodeRemoval(before, dirs.sizes(), keptData = !deleteData)
    }

    companion object {
        fun create(context: Context, dirs: OpenCodeDirs = OpenCodeDirs(context)): OpenCodeRuntimeInstaller {
            val app = context.applicationContext
            val client = com.wangzan101.mika.core.net.NetProxy.shared.client(
                OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS),
            )
            return OpenCodeRuntimeInstaller(
                dirs = dirs,
                http = { client },
                licenseBytes = { runCatching { app.assets.open("opencode/LICENSE").use { it.readBytes() } }.getOrNull() },
                abis = { Build.SUPPORTED_ABIS?.toList().orEmpty() },
                networkAllowed = { SandboxState.get(app).networkAllowed },
                freeBytes = { dirs.root.parentFile?.usableSpace ?: dirs.root.usableSpace },
            )
        }
    }
}

private fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n > 0) digest.update(buf, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private inline fun openCodeRunCatching(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
    }
}
