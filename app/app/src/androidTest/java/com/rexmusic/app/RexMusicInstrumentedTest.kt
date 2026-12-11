package com.rexmusic.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rexmusic.app.audio.dsp.DspPresets
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.domain.model.DspPresetType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RexMusicInstrumentedTest {

    private lateinit var context: Context
    private lateinit var db: RexMusicDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java).build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun appPackageNameMatchesRexMusicIdentity() {
        assertTrue(context.packageName.startsWith("com.rexmusic.app"))
    }

    @Test
    fun roomTrackDaoAndDspPipelineWorkOnDevice() = runBlocking {
        db.trackDao().upsertTrack(
            TrackEntity(
                contentUri = "content://test/track/1",
                title = "Instrumented Track",
                artist = "RexMusic",
                album = "Suite",
                durationMs = 120_000L,
                contentHash = "hash_inst_1"
            )
        )
        val tracks = db.trackDao().observeAllTracks().first()
        assertEquals(1, tracks.size)
        assertEquals("Instrumented Track", tracks[0].title)

        val dsp = RexDspEngine(context)
        dsp.configureSampleRate(48000)
        dsp.updateSettings(DspPresets.forPreset(DspPresetType.ROCK), smoothTransitionMs = 0)
        val buf = FloatArray(1024) { 0.25f }
        dsp.processStereoFloat(buf, 512)
        assertEquals("Rock", dsp.settings.value.presetName)
    }
}
