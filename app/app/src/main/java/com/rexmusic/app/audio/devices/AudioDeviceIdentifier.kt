package com.rexmusic.app.audio.devices

import android.media.AudioDeviceInfo
import android.os.Build
import com.rexmusic.app.domain.model.AudioOutputDeviceInfo
import com.rexmusic.app.domain.model.DeviceTypeCategory
import java.security.MessageDigest

/**
 * Generates stable privacy-preserving persistent device keys without relying on ephemeral
 * AudioDeviceInfo.id or assuming Bluetooth MAC addresses are always exposed.
 */
object AudioDeviceIdentifier {

    fun AudioDeviceInfo.toCategory(): DeviceTypeCategory {
        return when (type) {
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> DeviceTypeCategory.USB_DAC
            AudioDeviceInfo.TYPE_USB_HEADSET -> DeviceTypeCategory.USB_HEADSET
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> DeviceTypeCategory.WIRED_HEADPHONES
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> DeviceTypeCategory.WIRED_HEADSET
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> DeviceTypeCategory.BLUETOOTH_A2DP
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> DeviceTypeCategory.BUILTIN_SPEAKER
            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            type == AudioDeviceInfo.TYPE_BLE_BROADCAST))
                ) {
                    DeviceTypeCategory.BLUETOOTH_LE_AUDIO
                } else {
                    DeviceTypeCategory.OTHER
                }
            }
        }
    }

    fun AudioDeviceInfo.toPersistentId(): String {
        val category = toCategory()
        val normalizedName = normalizeProductName(productName?.toString().orEmpty(), category)
        val rawAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { address }.getOrNull().orEmpty()
        } else ""

        val sanitizedAddress = sanitizeAddress(rawAddress)
        return buildPersistentKey(
            category = category,
            normalizedProductName = normalizedName,
            sanitizedHardwareAddress = sanitizedAddress
        )
    }

    fun buildPersistentKey(
        category: DeviceTypeCategory,
        normalizedProductName: String,
        sanitizedHardwareAddress: String = ""
    ): String {
        val cleanName = normalizeProductName(normalizedProductName, category)
        val cleanAddr = sanitizeAddress(sanitizedHardwareAddress)
        val material = if (cleanAddr.isNotEmpty()) {
            "${category.name}|$cleanName|$cleanAddr"
        } else {
            "${category.name}|$cleanName"
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(20)
        return "dev_${category.name.lowercase()}_$digest"
    }

    fun AudioDeviceInfo.toAudioOutputDeviceInfo(isRouted: Boolean): AudioOutputDeviceInfo {
        val category = toCategory()
        val rawName = productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: category.label
        val displayName = if (category == DeviceTypeCategory.BUILTIN_SPEAKER) {
            "Phone Speaker"
        } else {
            rawName
        }
        return AudioOutputDeviceInfo(
            persistentDeviceKey = toPersistentId(),
            displayName = displayName,
            deviceType = category,
            androidDeviceType = type,
            isRouted = isRouted,
            isConnected = true
        )
    }

    fun isMediaOutputCandidate(device: AudioDeviceInfo): Boolean {
        if (!device.isSink) return false
        return when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_TELEPHONY,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> false
            else -> true
        }
    }

    internal fun normalizeProductName(raw: String, category: DeviceTypeCategory): String {
        val cleaned = raw.trim().lowercase()
            .replace(Regex("\\s+"), " ")
            .replace(Regex("[^a-z0-9 _-]"), "")
        return cleaned.ifBlank { category.name.lowercase() }
    }

    internal fun sanitizeAddress(address: String): String {
        val trimmed = address.trim().uppercase()
        if (trimmed.isEmpty() ||
            trimmed == "00:00:00:00:00:00" ||
            trimmed == "02:00:00:00:00:00" ||
            trimmed == "UNKNOWN"
        ) {
            return ""
        }
        return trimmed
    }
}
