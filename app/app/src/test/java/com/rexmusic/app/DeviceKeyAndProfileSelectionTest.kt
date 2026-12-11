package com.rexmusic.app

import android.media.AudioDeviceInfo
import com.rexmusic.app.audio.devices.AudioDeviceIdentifier
import com.rexmusic.app.audio.devices.AudioDeviceManager
import com.rexmusic.app.domain.model.DeviceTypeCategory
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceKeyAndProfileSelectionTest {

    @Test
    fun persistentKeysAreDeterministicAndProtectRedactedAddresses() {
        val key1 = AudioDeviceIdentifier.buildPersistentKey(
            category = DeviceTypeCategory.BLUETOOTH_A2DP,
            normalizedProductName = "WH-1000XM5",
            sanitizedHardwareAddress = ""
        )
        val key2 = AudioDeviceIdentifier.buildPersistentKey(
            category = DeviceTypeCategory.BLUETOOTH_A2DP,
            normalizedProductName = "wh-1000xm5 ",
            sanitizedHardwareAddress = "02:00:00:00:00:00"
        )
        assertEquals(key1, key2)
        assertTrue(key1.startsWith("dev_bluetooth_a2dp_"))

        // Two identical headphones with distinct exposed hardware addresses yield distinct keys
        val xm5UnitA = AudioDeviceIdentifier.buildPersistentKey(
            category = DeviceTypeCategory.BLUETOOTH_A2DP,
            normalizedProductName = "WH-1000XM5",
            sanitizedHardwareAddress = "AA:BB:CC:DD:EE:01"
        )
        val xm5UnitB = AudioDeviceIdentifier.buildPersistentKey(
            category = DeviceTypeCategory.BLUETOOTH_A2DP,
            normalizedProductName = "WH-1000XM5",
            sanitizedHardwareAddress = "AA:BB:CC:DD:EE:02"
        )
        assertNotEquals(xm5UnitA, xm5UnitB)
        // Sensitive raw MAC address must never appear in hashed persistent key
        assertTrue(!xm5UnitA.contains("AA:BB"))
    }

    @Test
    fun deviceSelectionRespectsExplicitRoutedDeviceAndPrioritizesMediaOutputs() {
        val speaker = mockk<AudioDeviceInfo> {
            every { isSink } returns true
            every { type } returns AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }
        val earpiece = mockk<AudioDeviceInfo> {
            every { isSink } returns true
            every { type } returns AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
        val btA2dp = mockk<AudioDeviceInfo> {
            every { isSink } returns true
            every { type } returns AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        }
        val usbDac = mockk<AudioDeviceInfo> {
            every { isSink } returns true
            every { type } returns AudioDeviceInfo.TYPE_USB_DEVICE
        }

        val candidates = listOf(speaker, btA2dp, usbDac).filter {
            AudioDeviceIdentifier.isMediaOutputCandidate(it)
        }
        assertEquals(false, AudioDeviceIdentifier.isMediaOutputCandidate(earpiece))

        // Without explicit routed device, USB DAC wins over BT A2DP and Speaker
        val bestByPriority = AudioDeviceManager.selectBestActiveDevice(null, candidates)
        assertEquals(usbDac, bestByPriority)

        // When AudioTrack explicitly routes to BT A2DP, routed device wins
        val explicitRouted = AudioDeviceManager.selectBestActiveDevice(btA2dp, candidates)
        assertEquals(btA2dp, explicitRouted)
    }
}
