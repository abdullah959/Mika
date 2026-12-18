package com.wangzan101.mika.smart.runtime

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

internal object OpenCodeTestSupport {
    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256(file: java.io.File): String = sha256(file.readBytes())

    /** Minimal ELF64 little-endian AArch64 executable with a PT_INTERP segment. */
    fun fakeElf(interpreter: String = OpenCodeRuntimeLock.ELF_INTERPRETER, machine: Int = 183, extraPadding: Int = 0): ByteArray {
        val interpBytes = interpreter.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        val phOff = 64
        val phSize = 56
        val interpOff = phOff + phSize
        val total = interpOff + interpBytes.size + extraPadding
        val b = ByteArray(total)
        b[0] = 0x7f; b[1] = 'E'.code.toByte(); b[2] = 'L'.code.toByte(); b[3] = 'F'.code.toByte()
        b[4] = 2 // ELFCLASS64
        b[5] = 1 // little endian
        b[6] = 1 // version
        b[16] = 3 // ET_DYN
        b[18] = (machine and 0xff).toByte()
        b[19] = ((machine shr 8) and 0xff).toByte()
        writeU32(b, 20, 1) // e_version
        writeU64(b, 32, phOff.toLong())
        writeU16(b, 52, 64) // e_ehsize
        writeU16(b, 54, phSize) // e_phentsize
        writeU16(b, 56, 1) // e_phnum
        writeU32(b, phOff, 3) // PT_INTERP
        writeU32(b, phOff + 4, 4) // PF_R
        writeU64(b, phOff + 8, interpOff.toLong())
        writeU64(b, phOff + 32, interpBytes.size.toLong())
        writeU64(b, phOff + 40, interpBytes.size.toLong())
        System.arraycopy(interpBytes, 0, b, interpOff, interpBytes.size)
        return b
    }

    fun writeU16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xff).toByte(); b[off + 1] = ((v shr 8) and 0xff).toByte()
    }

    fun writeU32(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xff).toByte(); b[off + 1] = ((v shr 8) and 0xff).toByte()
        b[off + 2] = ((v shr 16) and 0xff).toByte(); b[off + 3] = ((v shr 24) and 0xff).toByte()
    }

    fun writeU64(b: ByteArray, off: Int, v: Long) {
        for (i in 0 until 8) b[off + i] = ((v shr (8 * i)) and 0xff).toByte()
    }

    data class EntrySpec(
        val name: String,
        val bytes: ByteArray? = null,
        val mode: Int = 0b111_101_101, // 0755
        val symlinkTarget: String? = null,
        val hardlinkTarget: String? = null,
        val directory: Boolean = false,
    )

    fun tarGz(entries: List<EntrySpec>): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gz ->
            TarArchiveOutputStream(gz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                for (e in entries) {
                    val abs = e.name.startsWith("/")
                    val entry = when {
                        e.symlinkTarget != null -> TarArchiveEntry(e.name, TarConstants.LF_SYMLINK, abs).apply { linkName = e.symlinkTarget }
                        e.hardlinkTarget != null -> TarArchiveEntry(e.name, TarConstants.LF_LINK, abs).apply { linkName = e.hardlinkTarget }
                        e.directory -> TarArchiveEntry(if (e.name.endsWith("/")) e.name else "${e.name}/", abs)
                        else -> if (abs) TarArchiveEntry(e.name, true) else TarArchiveEntry(e.name)
                    }
                    if (e.bytes != null) entry.size = e.bytes.size.toLong()
                    entry.mode = e.mode
                    tar.putArchiveEntry(entry)
                    if (e.bytes != null) tar.write(e.bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        return out.toByteArray()
    }

    /** Small fake runtime spec + matching archive for installer tests. */
    fun fakeRuntime(
        version: String = "9.9.9-test",
        url: String = "http://127.0.0.1/fake.tar.gz",
        archiveOverride: ByteArray? = null,
        archiveShaOverride: String? = null,
        archiveBytesOverride: Long? = null,
        binaryBytes: ByteArray? = null,
    ): Triple<OpenCodeRuntimeSpec, ByteArray, ByteArray> {
        val binary = binaryBytes ?: fakeElf(extraPadding = 512)
        val archive = archiveOverride ?: tarGz(listOf(EntrySpec("opencode", bytes = binary, mode = 493)))
        val spec = OpenCodeRuntimeSpec(
            version = version,
            asset = "fake-opencode.tar.gz",
            url = url,
            archiveBytes = archiveBytesOverride ?: archive.size.toLong(),
            sha256 = archiveShaOverride ?: sha256(archive),
            sourceUrl = "https://example.invalid/release",
            license = "MIT",
            binaryName = "opencode",
            unpackedBinaryBytes = binary.size.toLong(),
            binarySha256 = sha256(binary),
            elfInterpreter = OpenCodeRuntimeLock.ELF_INTERPRETER,
            maxExtractBytes = 2L shl 20,
            maxEntries = 16,
        )
        return Triple(spec, archive, binary)
    }
}
