package com.rexmusic.app.service

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import androidx.lifecycle.LifecycleService
import com.rexmusic.app.audio.devices.AudioDeviceManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Dedicated audio routing monitor service ensuring AudioDeviceCallback and per-device
 * sound profile activation stay synchronized across Bluetooth, USB DAC, and wired output changes.
 */
@AndroidEntryPoint
class AudioRouteService : LifecycleService() {

    @Inject lateinit var audioDeviceManager: AudioDeviceManager

    private val binder = LocalBinder()

    inner class LocalBinder : Binder() {
        fun getDeviceManager(): AudioDeviceManager = audioDeviceManager
    }

    override fun onCreate() {
        super.onCreate()
        audioDeviceManager.startMonitoring()
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    override fun onDestroy() {
        audioDeviceManager.stopMonitoring()
        super.onDestroy()
    }
}
