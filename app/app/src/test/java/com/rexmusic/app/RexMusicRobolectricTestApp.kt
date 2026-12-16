package com.rexmusic.app

import android.annotation.SuppressLint
import android.app.Application
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.work.Configuration

/**
 * Lightweight Robolectric test application avoiding Hilt singleton DB initialization
 * and background AudioDeviceManager Room monitoring during unit tests.
 */
class RexMusicRobolectricTestApp : Application(), Configuration.Provider {

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setExecutor { runnable -> runnable.run() }
            .setTaskExecutor { runnable -> runnable.run() }
            .build()

    @SuppressLint("RestrictedApi")
    override fun onCreate() {
        super.onCreate()
        ArchTaskExecutor.getInstance().setDelegate(
            object : TaskExecutor() {
                override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
                override fun postToMainThread(runnable: Runnable) = runnable.run()
                override fun isMainThread(): Boolean = true
            }
        )
    }
}
