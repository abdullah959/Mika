package com.wangzan101.mika.smart.runtime

import com.wangzan101.mika.core.cap.sandbox.RootfsExtractor
import com.wangzan101.mika.core.cap.sandbox.UnsafeArchiveException
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission

/**
 * Strict tar.gz extractor for the OpenCode runtime archive.
 *
 * Unlike the Alpine rootfs (where absolute symlinks are expected inside PRoot), every entry and
 * symlink target must stay inside the destination directory. The tar reader strips leading slashes
 * from member names, so such entries land inside the destination; absolute link targets, `..`
 * escapes, symlink traversal, device/FIFO entries, and oversized archives are rejected.
 */
object OpenCodeArchive {
    fun extractTarGz(file: File, dest: File, maxBytes: Long, maxEntries: Int): Int {
        val count = file.inputStream().use { input ->
            extract(
                GzipCompressorInputStream(BufferedInputStream(input), true),
                dest, maxBytes, maxEntries,
            )
        }
        return count
    }

    internal fun extract(gzip: InputStream, dest: File, maxBytes: Long, maxEntries: Int): Int {
        val root = dest.toPath().toAbsolutePath().normalize()
        Files.createDirectories(root)
        var entries = 0
        var files = 0
        var bytes = 0L
        TarArchiveInputStream(BufferedInputStream(gzip)).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (++entries > maxEntries) throw UnsafeArchiveException("archive has more than $maxEntries entries")
                val rel = relativeName(entry.name)
                if (rel.isEmpty()) continue
                val target = resolveInside(root, rel, entry.name)
                when {
                    entry.isDirectory -> {
                        removeExisting(target, dirOk = true)
                        Files.createDirectories(target)
                        setMode(target, entry.mode, isDir = true)
                    }
                    entry.isSymbolicLink -> {
                        val link = entry.linkName
                        if (link.isEmpty() || link.startsWith("/") || link.contains('\u0000')) {
                            throw UnsafeArchiveException("symlink escapes destination: ${entry.name} -> $link")
                        }
                        val resolved = try {
                            target.parent.resolve(link).normalize()
                        } catch (e: InvalidPathException) {
                            throw UnsafeArchiveException("invalid symlink target: $link")
                        }
                        if (!resolved.startsWith(root) || resolved == root) {
                            throw UnsafeArchiveException("symlink escapes destination: ${entry.name} -> $link")
                        }
                        prepareParent(target)
                        removeExisting(target, dirOk = false)
                        Files.createSymbolicLink(target, target.fileSystem.getPath(link))
                    }
                    entry.isLink -> {
                        val linkRel = relativeName(entry.linkName)
                        if (linkRel.isEmpty()) throw UnsafeArchiveException("empty hardlink target: ${entry.name}")
                        val source = resolveInside(root, linkRel, entry.linkName)
                        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                            throw UnsafeArchiveException("hardlink target is not a regular file: ${entry.linkName}")
                        }
                        val size = Files.size(source)
                        addBytes(size, rel) { bytes += it; if (bytes > maxBytes) throw UnsafeArchiveException("archive exceeds $maxBytes bytes at: $rel") }
                        prepareParent(target)
                        removeExisting(target, dirOk = false)
                        Files.copy(source, target, LinkOption.NOFOLLOW_LINKS, StandardCopyOption.COPY_ATTRIBUTES)
                        files++
                    }
                    entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO -> throw UnsafeArchiveException("device entry is not allowed: ${entry.name}")
                    entry.isFile -> {
                        addBytes(entry.size, rel) { bytes += it; if (bytes > maxBytes) throw UnsafeArchiveException("archive exceeds $maxBytes bytes at: $rel") }
                        prepareParent(target)
                        removeExisting(target, dirOk = false)
                        Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                            tar.copyTo(out)
                        }
                        setMode(target, entry.mode, isDir = false)
                        files++
                    }
                    else -> throw UnsafeArchiveException("unsupported archive entry: ${entry.name}")
                }
            }
        }
        return files
    }

    private inline fun addBytes(size: Long, name: String, update: (Long) -> Unit) {
        if (size < 0) throw UnsafeArchiveException("invalid entry size at: $name")
        update(size)
    }

    private fun relativeName(name: String): String {
        if (name.isEmpty()) return ""
        if (name.startsWith("/") || name.startsWith("\\") || name.contains('\u0000')) {
            throw UnsafeArchiveException("absolute path in archive: $name")
        }
        var n = name.replace('\\', '/')
        while (n.startsWith("./")) n = n.substring(2)
        if (n == ".") n = ""
        n = n.trimEnd('/')
        if (n.isEmpty()) return ""
        // Reject any parent traversal before resolution (also catches Windows-style segments).
        if (n.split('/').any { it == ".." }) throw UnsafeArchiveException("path escapes destination: $name")
        return n
    }

    private fun resolveInside(root: Path, rel: String, original: String): Path {
        val p = try {
            root.resolve(rel).normalize()
        } catch (e: InvalidPathException) {
            throw UnsafeArchiveException("invalid path in archive: ${e.message}")
        }
        if (p == root || !p.startsWith(root)) throw UnsafeArchiveException("path escapes destination: $original")
        var cur = root
        for (part in root.relativize(p).toList().dropLast(1)) {
            cur = cur.resolve(part)
            if (Files.isSymbolicLink(cur)) throw UnsafeArchiveException("path goes through a symlink: $original")
        }
        return p
    }

    private fun prepareParent(target: Path) {
        target.parent?.let { Files.createDirectories(it) }
    }

    private fun removeExisting(target: Path, dirOk: Boolean) {
        if (Files.isSymbolicLink(target)) {
            Files.delete(target)
        } else if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!dirOk) Files.delete(target)
        } else if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(target)
        }
    }

    private fun setMode(target: Path, tarMode: Int, isDir: Boolean) {
        var m = (tarMode and 0x1ff) or 0x180
        if (isDir) m = m or 0x40
        if (m == 0) m = 0x1a4 // 0644
        val bits = listOf(
            0x100 to PosixFilePermission.OWNER_READ,
            0x80 to PosixFilePermission.OWNER_WRITE,
            0x40 to PosixFilePermission.OWNER_EXECUTE,
            0x20 to PosixFilePermission.GROUP_READ,
            0x10 to PosixFilePermission.GROUP_WRITE,
            0x8 to PosixFilePermission.GROUP_EXECUTE,
            0x4 to PosixFilePermission.OTHERS_READ,
            0x2 to PosixFilePermission.OTHERS_WRITE,
            0x1 to PosixFilePermission.OTHERS_EXECUTE,
        )
        Files.setPosixFilePermissions(target, bits.filter { (bit, _) -> m and bit != 0 }.mapTo(mutableSetOf()) { it.second })
    }

    fun deleteTree(dir: File) {
        runCatching { RootfsExtractor.deleteTree(dir) }
    }
}

/** Minimal ELF64 little-endian inspector for the pinned musl AArch64 OpenCode binary. */
object OpenCodeElf {
    private const val ET_DYN = 3
    private const val PT_INTERP = 3L
    private const val EM_AARCH64 = 183
    private const val MAX_PHNUM = 128

    /** Returns the PT_INTERP string (e.g. `/lib/ld-musl-aarch64.so.1`) or null if not a valid AArch64 ELF64. */
    fun interpreter(file: File): String? {
        if (!file.isFile) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 64) return null
                val ident = ByteArray(16)
                raf.seek(0)
                raf.readFully(ident)
                if (ident[0] != 0x7f.toByte() || ident[1] != 'E'.code.toByte() || ident[2] != 'L'.code.toByte() || ident[3] != 'F'.code.toByte()) return null
                if (ident[4].toInt() != 2 || ident[5].toInt() != 1) return null // ELFCLASS64, little-endian
                val machine = readU16(raf, 18)
                if (machine != EM_AARCH64) return null
                val phoff = readU64(raf, 32)
                val phentsize = readU16(raf, 54)
                val phnum = readU16(raf, 56)
                if (phentsize < 56 || phnum <= 0 || phnum > MAX_PHNUM || phoff < 0 || phoff + phentsize.toLong() * phnum > raf.length()) return null
                for (i in 0 until phnum) {
                    val base = phoff + phentsize.toLong() * i
                    val type = readU32(raf, base)
                    if (type != PT_INTERP) continue
                    val offset = readU64(raf, base + 8)
                    val filesz = readU64(raf, base + 32)
                    if (offset < 0 || filesz <= 0 || filesz > 4096 || offset + filesz > raf.length()) return null
                    val bytes = ByteArray(filesz.toInt())
                    raf.seek(offset)
                    raf.readFully(bytes)
                    val end = bytes.indexOf(0).let { if (it < 0) bytes.size else it }
                    return bytes.copyOfRange(0, end).toString(Charsets.UTF_8)
                }
                null
            }
        }.getOrNull()
    }

    private fun readU16(raf: RandomAccessFile, offset: Long): Int {
        raf.seek(offset)
        val b = ByteArray(2)
        raf.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff
    }

    private fun readU32(raf: RandomAccessFile, offset: Long): Long {
        raf.seek(offset)
        val b = ByteArray(4)
        raf.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
    }

    private fun readU64(raf: RandomAccessFile, offset: Long): Long {
        raf.seek(offset)
        val b = ByteArray(8)
        raf.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).long
    }
}
