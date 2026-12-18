package com.wangzan101.mika.smart.runtime

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Sizes of the app-private OpenCode storage, measured without following symlinks. */
data class OpenCodeSizes(
    val runtimeBytes: Long = 0L,
    val configBytes: Long = 0L,
    val dataBytes: Long = 0L,
    val cacheBytes: Long = 0L,
    val downloadsBytes: Long = 0L,
) {
    val totalBytes: Long get() = runtimeBytes + configBytes + dataBytes + cacheBytes + downloadsBytes
}

/**
 * Host layout for the OpenCode prototype, kept outside the Alpine rootfs:
 *
 * ```
 * files/opencode/
 *   runtime/<version>/   extracted pinned OpenCode binary + LICENSE (read-only modes)
 *   config/opencode.json config written by Nusa before each start (no plaintext secrets)
 *   data/                OpenCode sessions/DB, survives runtime updates and sandbox reset
 *   cache/               disposable
 *   downloads/           .part download files, removed after install/failure
 *   state.json           installed version, archive SHA-256, install time, previous version
 * ```
 */
class OpenCodeDirs(val root: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "opencode"))

    val runtime: File get() = File(root, "runtime")
    val config: File get() = File(root, "config")
    val data: File get() = File(root, "data")
    val cache: File get() = File(root, "cache")
    val downloads: File get() = File(root, "downloads")
    val stateFile: File get() = File(root, "state.json")
    val licenseFile: File get() = File(root, OpenCodeRuntimeLock.LICENSE_FILE)
    val customProviderFile: File get() = File(root, "custom-provider.bin")
    val configFile: File get() = File(config, "opencode.json")

    fun runtimeDir(version: String = OpenCodeRuntimeLock.VERSION): File = File(runtime, version)
    fun binary(version: String = OpenCodeRuntimeLock.VERSION): File = File(runtimeDir(version), OpenCodeRuntimeLock.BINARY)
    fun configDirGuestSource(): File = config
    fun dataDirGuestSource(): File = data
    fun cacheDirGuestSource(): File = cache

    fun sizes(): OpenCodeSizes = OpenCodeSizes(
        runtimeBytes = treeBytes(runtime),
        configBytes = treeBytes(config),
        dataBytes = treeBytes(data),
        cacheBytes = treeBytes(cache),
        downloadsBytes = treeBytes(downloads),
    )

    /** Creates the writable host directories; runtime is created by the installer. */
    fun ensureWritableDirs() {
        config.mkdirs()
        data.mkdirs()
        cache.mkdirs()
        downloads.mkdirs()
    }

    companion object {
        fun treeBytes(root: File): Long {
            val path = root.toPath()
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return 0L
            if (Files.isSymbolicLink(path) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                return runCatching { Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).size() }.getOrDefault(0L)
            }
            var total = 0L
            runCatching {
                Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (attrs.isRegularFile) total += attrs.size()
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
                })
            }
            return total
        }
    }
}
