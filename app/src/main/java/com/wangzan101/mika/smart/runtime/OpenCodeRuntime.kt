package com.wangzan101.mika.smart.runtime

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** One pinned OpenCode runtime release. The real values live in [OpenCodeRuntimeLock]. */
data class OpenCodeRuntimeSpec(
    val version: String,
    val asset: String,
    val url: String,
    val archiveBytes: Long,
    val sha256: String,
    val sourceUrl: String,
    val license: String,
    val binaryName: String = "opencode",
    val unpackedBinaryBytes: Long = 0L,
    val binarySha256: String = "",
    val guestDir: String = "/opt/nusa/opencode",
    val guestBinary: String = "/opt/nusa/opencode/opencode",
    val elfInterpreter: String = "/lib/ld-musl-aarch64.so.1",
    val maxExtractBytes: Long = 300L shl 20,
    val maxEntries: Int = 64,
) {
    val versionDirName: String get() = version
    val archiveName: String get() = asset
}

/**
 * Pinned OpenCode release used by the Smart mode prototype.
 * Keep in sync with `tools/opencode/opencode.lock`; `OpenCodeRuntimeTest` checks both.
 */
object OpenCodeRuntimeLock {
    const val VERSION = "2.6.3"
    const val ASSET = "opencode-linux-arm64-musl.tar.gz"
    const val URL = "https://github.com/anomalyco/opencode/releases/download/v2.6.3/opencode-linux-arm64-musl.tar.gz"
    const val ARCHIVE_BYTES = 125_219_281L
    const val SHA256 = "9cf11e5264e9343f179873923b753f2e1683a57d56a876c3eca96143e597b6c6"
    const val BINARY_SHA256 = "1fe691f1931a192a4fdbddaa0c3265170e5f5712e334c7e5eb88515478fdee4f"
    const val SOURCE_URL = "https://github.com/anomalyco/opencode/releases/tag/v2.6.3"
    const val LICENSE = "MIT"
    const val LICENSE_FILE = "LICENSE"
    const val BINARY = "opencode"
    const val UNPACKED_BINARY_BYTES = 258_481_256L
    const val GUEST_DIR = "/opt/nusa/opencode"
    const val GUEST_BINARY = "/opt/nusa/opencode/opencode"
    const val ELF_INTERPRETER = "/lib/ld-musl-aarch64.so.1"
    const val MAX_EXTRACT_BYTES = 300L shl 20
    const val MAX_ENTRIES = 64

    val SPEC = OpenCodeRuntimeSpec(
        version = VERSION,
        asset = ASSET,
        url = URL,
        archiveBytes = ARCHIVE_BYTES,
        sha256 = SHA256,
        sourceUrl = SOURCE_URL,
        license = LICENSE,
        binaryName = BINARY,
        unpackedBinaryBytes = UNPACKED_BINARY_BYTES,
        binarySha256 = BINARY_SHA256,
        guestDir = GUEST_DIR,
        guestBinary = GUEST_BINARY,
        elfInterpreter = ELF_INTERPRETER,
        maxExtractBytes = MAX_EXTRACT_BYTES,
        maxEntries = MAX_ENTRIES,
    )

    /** Compares a lock file with the compiled constants; empty list means they agree. */
    fun lockMismatches(lockText: String): List<String> {
        val o = runCatching { Json.parseToJsonElement(lockText).jsonObject }.getOrElse { return listOf("lock file is not valid JSON: ${it.message}") }
        val bad = mutableListOf<String>()
        fun str(key: String, expected: String) {
            val actual = o[key]?.jsonPrimitive?.contentOrNull
            if (actual != expected) bad += "$key: lock=$actual compiled=$expected"
        }
        fun num(key: String, expected: Long) {
            val actual = o[key]?.jsonPrimitive?.longOrNull
            if (actual != expected) bad += "$key: lock=$actual compiled=$expected"
        }
        str("version", VERSION)
        str("asset", ASSET)
        str("url", URL)
        num("size", ARCHIVE_BYTES)
        str("sha256", SHA256)
        str("source", SOURCE_URL)
        str("license", LICENSE)
        str("licenseFile", LICENSE_FILE)
        str("binary", BINARY)
        num("unpackedBinaryBytes", UNPACKED_BINARY_BYTES)
        str("binarySha256", BINARY_SHA256)
        str("guestDir", GUEST_DIR)
        str("guestBinary", GUEST_BINARY)
        str("elfInterpreter", ELF_INTERPRETER)
        return bad
    }
}

/** Persisted installer state (`files/opencode/state.json`). */
data class OpenCodeRuntimeState(
    val installedVersion: String? = null,
    val installedSha256: String? = null,
    val installedAtMs: Long? = null,
    val previousVersion: String? = null,
    val archiveBytes: Long? = null,
    val extractedBytes: Long? = null,
    val elfInterpreter: String? = null,
    val lastError: String? = null,
) {
    val installed: Boolean get() = !installedVersion.isNullOrBlank()

    fun toJson(): JsonObject = JsonObject(buildMap {
        installedVersion?.let { put("installedVersion", kotlinx.serialization.json.JsonPrimitive(it)) }
        installedSha256?.let { put("installedSha256", kotlinx.serialization.json.JsonPrimitive(it)) }
        installedAtMs?.let { put("installedAt", kotlinx.serialization.json.JsonPrimitive(it)) }
        previousVersion?.let { put("previousVersion", kotlinx.serialization.json.JsonPrimitive(it)) }
        archiveBytes?.let { put("archiveBytes", kotlinx.serialization.json.JsonPrimitive(it)) }
        extractedBytes?.let { put("extractedBytes", kotlinx.serialization.json.JsonPrimitive(it)) }
        elfInterpreter?.let { put("elfInterpreter", kotlinx.serialization.json.JsonPrimitive(it)) }
        lastError?.let { put("lastError", kotlinx.serialization.json.JsonPrimitive(it)) }
    })

    companion object {
        fun parse(text: String): OpenCodeRuntimeState? = runCatching {
            val o = Json.parseToJsonElement(text).jsonObject
            fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
            fun n(k: String) = o[k]?.jsonPrimitive?.longOrNull
            OpenCodeRuntimeState(
                installedVersion = s("installedVersion"),
                installedSha256 = s("installedSha256"),
                installedAtMs = n("installedAt"),
                previousVersion = s("previousVersion"),
                archiveBytes = n("archiveBytes"),
                extractedBytes = n("extractedBytes"),
                elfInterpreter = s("elfInterpreter"),
                lastError = s("lastError"),
            )
        }.getOrNull()
    }
}

/** Outcome of verifying the runtime files on disk against the pinned lock. */
data class OpenCodeVerifyResult(
    val ok: Boolean,
    val version: String = OpenCodeRuntimeLock.VERSION,
    val binaryExists: Boolean = false,
    val binaryBytes: Long = 0L,
    val expectedBinaryBytes: Long = OpenCodeRuntimeLock.UNPACKED_BINARY_BYTES,
    val actualBinarySha256: String? = null,
    val expectedBinarySha256: String = OpenCodeRuntimeLock.BINARY_SHA256,
    val expectedArchiveSha256: String = OpenCodeRuntimeLock.SHA256,
    val elfInterpreter: String? = null,
    val expectedElfInterpreter: String = OpenCodeRuntimeLock.ELF_INTERPRETER,
    val extractedBytes: Long = 0L,
    val reason: String? = null,
) {
    fun describe(): String = buildString {
        append(if (ok) "verified" else "FAILED")
        append(" · v$version")
        append(" · binary $binaryBytes bytes")
        append(" · extracted ${formatBytes(extractedBytes)}")
        append(" · archive sha256 ${expectedArchiveSha256.take(16)}…")
        append(" · binary sha256 ${actualBinarySha256 ?: "missing"}")
        append(" · ELF ${elfInterpreter ?: "missing"}")
        reason?.let { append(" · reason: $it") }
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(java.util.Locale.US, "%.2f GiB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MiB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format(java.util.Locale.US, "%.1f KiB", bytes / 1024.0)
    else -> "$bytes B"
}
