package com.wangzan101.mika.core.self

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Live phone state for `system_info`: battery, charging, power saving, screen, network,
 * uptime, RAM and storage. Only public runtime facts; never identifiers, accounts, SIM or
 * phone numbers, installed-app content, or anything secret. Unknown fields stay null and are
 * left out of the JSON instead of being guessed.
 */
data class SelfSystemInfo(
    /** 0..100, or null when the platform did not report a level. */
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val powerSave: Boolean? = null,
    val screenOn: Boolean? = null,
    /** One of: wifi, cellular, ethernet, vpn, other, none; null when unknown. */
    val network: String? = null,
    val metered: Boolean? = null,
    val uptimeMs: Long? = null,
    val ramTotalBytes: Long? = null,
    val ramAvailableBytes: Long? = null,
    val storageTotalBytes: Long? = null,
    val storageFreeBytes: Long? = null,
)

private val NETWORKS = setOf("wifi", "cellular", "ethernet", "vpn", "other", "none")

/** Null fields are omitted; network is only written when it is one of the known labels. */
fun SelfSystemInfo.toJson(): JsonObject = buildJsonObject {
    batteryPercent?.coerceIn(0, 100)?.let { put("batteryPercent", it) }
    charging?.let { put("charging", it) }
    powerSave?.let { put("powerSave", it) }
    screenOn?.let { put("screenOn", it) }
    network?.takeIf { it in NETWORKS }?.let { put("network", it) }
    metered?.let { put("metered", it) }
    uptimeMs?.takeIf { it >= 0 }?.let { put("uptimeMs", it) }
    ramTotalBytes?.takeIf { it > 0 }?.let { put("ramTotalBytes", it) }
    ramAvailableBytes?.takeIf { it >= 0 }?.let { put("ramAvailableBytes", it) }
    storageTotalBytes?.takeIf { it > 0 }?.let { put("storageTotalBytes", it) }
    storageFreeBytes?.takeIf { it >= 0 }?.let { put("storageFreeBytes", it) }
}
