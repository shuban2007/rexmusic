package com.rexmusic.app.data.youtube

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.domain.model.OnlineCollectionKind
import com.rexmusic.app.domain.model.SavedOnlineCollection
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class YouTubeSessionIsolationEngineTest {

    private fun creds(tag: String): YouTubeMusicCredentials = YouTubeMusicCredentials(
        cookieHeader = "SAPISID=sap_$tag; __Secure-1PAPISID=s1p_$tag; __Secure-3PAPISID=s3p_$tag; SID=sid_$tag",
        sapisid = "sap_$tag",
        authUserIndex = "0"
    )

    private fun session(name: String, email: String): YouTubeMusicAccountSession = YouTubeMusicAccountSession(
        isConnected = true,
        isVerified = true,
        needsReauth = false,
        displayName = name,
        handleOrEmail = email
    )

    @Test
    fun `swapYouTubeBucket isolates YT preferences while preserving Spotify and local entries`() {
        val spotifyAlbum = SavedOnlineCollection(
            key = "sp_alb_123",
            kind = OnlineCollectionKind.ALBUM,
            browseId = "spotify:album:123",
            title = "Spotify Album"
        )
        val spotifyArtist = SavedOnlineCollection(
            key = "sp_art_weeknd",
            kind = OnlineCollectionKind.ARTIST,
            browseId = "spotify:artist:weeknd",
            title = "The Weeknd"
        )
        val ytArtistA = SavedOnlineCollection(
            key = "yt_art_UCWEEKND",
            kind = OnlineCollectionKind.ARTIST,
            browseId = "UCWEEKND",
            title = "The Weeknd"
        )
        val ytArtistOnlyA = SavedOnlineCollection(
            key = "yt_art_UCALPHA",
            kind = OnlineCollectionKind.ARTIST,
            browseId = "UCALPHA",
            title = "Alpha Artist"
        )
        val ytAlbumA = SavedOnlineCollection(
            key = "yt_alb_MPRE_A",
            kind = OnlineCollectionKind.ALBUM,
            browseId = "MPRE_A",
            title = "Alpha Album"
        )

        val globalA = YouTubeSessionIsolationEngine.GlobalPreferenceSlices(
            pinnedYtPlaylists = mapOf("spotify:playlist:gym" to 10L, "ytm_pl_alpha" to 20L),
            pinnedAlbums = mapOf("sp_alb_123" to 1L, "local album::local artist" to 2L, "yt_alb_MPRE_A" to 3L),
            favoriteAlbumKeys = setOf("sp_alb_123", "local album::local artist", "yt_alb_MPRE_A"),
            favoritePlaylistKeys = setOf("pl_42", "sp_pl_99", "yt_pl_alpha"),
            subscribedArtists = setOf("the weeknd", "alpha artist"),
            pinnedArtists = mapOf("local band" to 5L, "alpha artist" to 6L),
            savedOnlineCollections = listOf(spotifyAlbum, spotifyArtist, ytArtistA, ytArtistOnlyA, ytAlbumA)
        )

        val bucketA = YouTubeSessionIsolationEngine.extractYouTubeBucket(
            global = globalA,
            trackedArtistSubKeys = setOf("alpha artist"),
            trackedArtistPinKeys = setOf("alpha artist")
        )
        assertEquals(setOf("ytm_pl_alpha"), bucketA.pinnedYtPlaylists.keys)
        assertEquals(setOf("yt_alb_MPRE_A"), bucketA.ytPinnedAlbums.keys)
        assertEquals(setOf("yt_alb_MPRE_A"), bucketA.ytFavoriteAlbumKeys)
        assertEquals(setOf("yt_pl_alpha"), bucketA.ytFavoritePlaylistKeys)
        assertEquals(setOf("alpha artist"), bucketA.ytSubscribedArtistKeys)
        assertEquals(setOf("alpha artist"), bucketA.ytPinnedArtistKeys.keys)
        assertEquals(setOf("yt_art_UCWEEKND", "yt_art_UCALPHA", "yt_alb_MPRE_A"), bucketA.ytSavedCollections.map { it.key }.toSet())

        // Swap from Account A -> blank Account B
        val globalB = YouTubeSessionIsolationEngine.swapYouTubeBucket(globalA, bucketA, incoming = null)
        assertEquals(setOf("spotify:playlist:gym"), globalB.pinnedYtPlaylists.keys)
        assertEquals(setOf("sp_alb_123", "local album::local artist"), globalB.pinnedAlbums.keys)
        assertEquals(setOf("sp_alb_123", "local album::local artist"), globalB.favoriteAlbumKeys)
        assertEquals(setOf("pl_42", "sp_pl_99"), globalB.favoritePlaylistKeys)
        // Shared artist name "the weeknd" MUST stay because Spotify follows The Weeknd!
        assertEquals(setOf("the weeknd"), globalB.subscribedArtists)
        assertEquals(setOf("local band"), globalB.pinnedArtists.keys)
        assertEquals(setOf("sp_alb_123", "sp_art_weeknd"), globalB.savedOnlineCollections.map { it.key }.toSet())

        // Swap back Account B -> Account A restores Account A's YT items completely
        val restoredA = YouTubeSessionIsolationEngine.swapYouTubeBucket(
            globalB,
            YouTubeSessionIsolationEngine.YouTubeAccountPrefsBucket(),
            incoming = bucketA
        )
        assertEquals(setOf("spotify:playlist:gym", "ytm_pl_alpha"), restoredA.pinnedYtPlaylists.keys)
        assertEquals(setOf("sp_alb_123", "local album::local artist", "yt_alb_MPRE_A"), restoredA.favoriteAlbumKeys)
        assertEquals(setOf("pl_42", "sp_pl_99", "yt_pl_alpha"), restoredA.favoritePlaylistKeys)
        assertEquals(setOf("the weeknd", "alpha artist"), restoredA.subscribedArtists)
        assertTrue(restoredA.savedOnlineCollections.any { it.key == "yt_alb_MPRE_A" })
    }

    @Test
    fun `UserPreferencesRepository swaps per-account YT library prefs and audits Room owner mismatch`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(context)
        repo.clearYouTubeMusicSession()
        repo.setOnlineModeEnabled(true)
        repo.setActiveOnlineSource("YOUTUBE_MUSIC")

        val acctA = repo.upsertYouTubeVaultAccount(
            credentials = creds("isoA"),
            account = session("Account A", "isoa@gmail.com"),
            activate = true
        ).getOrThrow().accountId

        // Seed Spotify + Local + Account A YT prefs
        repo.setPlaylistFavorite("pl_7", true)
        repo.setPlaylistFavorite("sp_pl_gym", true)
        repo.setYtPlaylistPinned("ytm_pl_a1", true, 100L)
        repo.setAlbumFavorite("yt_alb_A1", true)
        repo.setArtistSubscribed("alpha_yt_only", true, isYouTubeArtist = true)
        repo.upsertSavedOnlineCollection(
            SavedOnlineCollection(
                key = "sp_alb_keep",
                kind = OnlineCollectionKind.ALBUM,
                browseId = "spotify:album:keep",
                title = "Keep Spotify"
            )
        )
        repo.upsertSavedOnlineCollection(
            SavedOnlineCollection(
                key = "yt_alb_A1",
                kind = OnlineCollectionKind.ALBUM,
                browseId = "MPRE_A1",
                title = "Account A Album"
            )
        )

        // Add & activate Account B -> Account A's YT items MUST disappear immediately
        val acctB = repo.upsertYouTubeVaultAccount(
            credentials = creds("isoB"),
            account = session("Account B", "isob@gmail.com"),
            activate = true
        ).getOrThrow().accountId

        val snapB = repo.preferences.first()
        assertEquals(acctB, snapB.youtubeActiveAccountId)
        assertFalse(snapB.pinnedYtPlaylists.containsKey("ytm_pl_a1"))
        assertFalse("yt_alb_A1" in snapB.favoriteAlbumKeys)
        assertFalse("alpha_yt_only" in snapB.subscribedArtists)
        assertTrue(snapB.savedOnlineCollections.none { it.key == "yt_alb_A1" })
        // Spotify & Local MUST remain untouched
        assertTrue("pl_7" in snapB.favoritePlaylistKeys)
        assertTrue("sp_pl_gym" in snapB.favoritePlaylistKeys)
        assertTrue(snapB.savedOnlineCollections.any { it.key == "sp_alb_keep" })

        // Simulate stale Room owner tag from Account A -> audit MUST flag needsRoomWipe
        repo.setYouTubeRoomOwnerAccountId(acctA)
        val audit = repo.reconcileYouTubeIsolationState(hasRoomRows = true)
        assertTrue(audit.needsRoomWipe)
        assertFalse(audit.isClean)

        // Add Account B's own YT pin, then switch back to Account A -> Account A restored cleanly
        repo.setYtPlaylistPinned("ytm_pl_b1", true, 200L)
        repo.activateYouTubeVaultAccount(acctA)
        val snapARestored = repo.preferences.first()
        assertEquals(acctA, snapARestored.youtubeActiveAccountId)
        assertTrue(snapARestored.pinnedYtPlaylists.containsKey("ytm_pl_a1"))
        assertFalse(snapARestored.pinnedYtPlaylists.containsKey("ytm_pl_b1"))
        assertTrue("yt_alb_A1" in snapARestored.favoriteAlbumKeys)
        assertTrue("alpha_yt_only" in snapARestored.subscribedArtists)
        assertTrue(snapARestored.savedOnlineCollections.any { it.key == "yt_alb_A1" })

        // Clean up
        repo.clearYouTubeMusicSession()
        val afterClear = repo.preferences.first()
        assertTrue(afterClear.youtubeSavedAccounts.isEmpty())
        assertTrue("sp_pl_gym" in afterClear.favoritePlaylistKeys)
        assertTrue("pl_7" in afterClear.favoritePlaylistKeys)
    }
}
