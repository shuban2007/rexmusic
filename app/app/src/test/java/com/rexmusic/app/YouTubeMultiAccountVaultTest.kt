package com.rexmusic.app.data.youtube

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.domain.model.YouTubeAccountLimitException
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class YouTubeMultiAccountVaultTest {

    private fun sampleCreds(tag: String, pageId: String = ""): YouTubeMusicCredentials =
        YouTubeMusicCredentials(
            cookieHeader = "SAPISID=sap_$tag; __Secure-1PAPISID=p1_$tag; __Secure-3PAPISID=p3_$tag; SID=sid_$tag; __Secure-1PSID=psid_$tag",
            sapisid = "sap_$tag",
            visitorData = "vd_$tag",
            clientVersion = "1.20250312.01.00",
            dataSyncId = if (pageId.isNotBlank()) "$pageId||123" else "",
            pageId = pageId,
            authUserIndex = "0"
        )

    private fun sampleSession(name: String, email: String, pageId: String = ""): YouTubeMusicAccountSession =
        YouTubeMusicAccountSession(
            isConnected = true,
            isVerified = true,
            needsReauth = false,
            displayName = name,
            handleOrEmail = email,
            pageId = pageId,
            lastSyncedAtMs = 1_000L
        )

    @Test
    fun `computeAccountId is stable across rotated SAPISID and isolates Brand Accounts`() {
        val id1 = YouTubeAccountVaultEngine.computeAccountId(
            sampleSession("Alex", "Alex@Gmail.com"),
            sampleCreds("old_cookie")
        )
        val id2 = YouTubeAccountVaultEngine.computeAccountId(
            sampleSession("Alex", "alex@gmail.com"),
            sampleCreds("new_rotated_cookie")
        )
        assertEquals("Re-auth with rotated SAPISID must map to same account slot", id1, id2)

        val brandId = YouTubeAccountVaultEngine.computeAccountId(
            sampleSession("Alex Studio", "alex@gmail.com", pageId = "1029384756"),
            sampleCreds("brand_cookie", pageId = "1029384756")
        )
        assertNotEquals("Brand Account with distinct pageId must stay isolated", id1, brandId)
    }

    @Test
    fun `vault enforces strict 5 account limit and allows re-auth of existing slot when full`() {
        var vault = YouTubeAccountVaultEngine.VaultState(emptyList(), "")
        for (i in 1..5) {
            val res = YouTubeAccountVaultEngine.upsertAccount(
                current = vault,
                session = sampleSession("User $i", "user$i@gmail.com"),
                credentials = sampleCreds("u$i"),
                activate = true,
                nowMs = i * 100L
            )
            assertTrue("Account $i should succeed", res.isSuccess)
            vault = res.getOrThrow().first
        }
        assertEquals(5, vault.accounts.size)
        assertFalse(YouTubeAccountVaultEngine.canAddAnotherAccount(vault.accounts))

        // Attempting to add a 6th distinct account fails with typed exception and leaves all 5 untouched
        val sixth = YouTubeAccountVaultEngine.upsertAccount(
            current = vault,
            session = sampleSession("User 6", "user6@gmail.com"),
            credentials = sampleCreds("u6"),
            activate = true,
            nowMs = 600L
        )
        assertTrue(sixth.isFailure)
        assertTrue(sixth.exceptionOrNull() is YouTubeAccountLimitException)
        assertTrue(sixth.exceptionOrNull()!!.message!!.contains("5"))
        assertEquals(5, vault.accounts.size)

        // Re-authenticating account 2 with rotated cookies updates slot 2 in-place without exceeding 5
        val reauth = YouTubeAccountVaultEngine.upsertAccount(
            current = vault,
            session = sampleSession("User 2 Refreshed", "user2@gmail.com"),
            credentials = sampleCreds("u2_rotated"),
            activate = true,
            nowMs = 700L
        )
        assertTrue(reauth.isSuccess)
        val updatedVault = reauth.getOrThrow().first
        assertEquals(5, updatedVault.accounts.size)
        assertEquals("User 2 Refreshed", updatedVault.activeAccount?.displayName)
        assertEquals("sap_u2_rotated", updatedVault.activeAccount?.sapisid)
    }

    @Test
    fun `removeAccount keeps active intact when removing other and promotes MRU when removing active`() {
        var vault = YouTubeAccountVaultEngine.VaultState(emptyList(), "")
        val ids = mutableListOf<String>()
        for (i in 1..3) {
            val (next, stored) = YouTubeAccountVaultEngine.upsertAccount(
                current = vault,
                session = sampleSession("User $i", "u$i@gmail.com"),
                credentials = sampleCreds("k$i"),
                activate = true,
                nowMs = i * 1_000L
            ).getOrThrow()
            vault = next
            ids.add(stored.accountId)
        }
        // Active is User 3 (ts 3000)
        assertEquals(ids[2], vault.activeAccountId)

        // Remove inactive User 1 -> active remains User 3
        val rmInactive = YouTubeAccountVaultEngine.removeAccount(vault, ids[0])
        assertFalse(rmInactive.removedWasActive)
        assertEquals(ids[2], rmInactive.updatedVault.activeAccountId)
        assertEquals(2, rmInactive.updatedVault.accounts.size)

        // Remove active User 3 -> promotes MRU remaining (User 2)
        val rmActive = YouTubeAccountVaultEngine.removeAccount(rmInactive.updatedVault, ids[2])
        assertTrue(rmActive.removedWasActive)
        assertEquals(ids[1], rmActive.updatedVault.activeAccountId)
        assertNotNull(rmActive.nextActiveAccount)
        assertEquals("User 2", rmActive.nextActiveAccount?.displayName)

        // Remove last remaining User 2 -> clean empty state
        val rmLast = YouTubeAccountVaultEngine.removeAccount(rmActive.updatedVault, ids[1])
        assertTrue(rmLast.removedWasActive)
        assertNull(rmLast.nextActiveAccount)
        assertTrue(rmLast.updatedVault.accounts.isEmpty())
    }

    @Test
    fun `decodeVault handles corrupted json and sanitizeAndDeduplicate repairs duplicates and dangling activeId`() {
        assertTrue(YouTubeAccountVaultEngine.decodeVault("{not-valid-json").isEmpty())

        val valid = YouTubeAccountVaultEngine.StoredYouTubeAccount(
            accountId = "ytm_a",
            displayName = "A New",
            handleOrEmail = "a@gmail.com",
            cookieHeader = sampleCreds("a2").cookieHeader,
            sapisid = "sap_a2",
            lastUsedAtMs = 200L
        )
        val olderDup = valid.copy(displayName = "A Old", sapisid = "sap_a1", lastUsedAtMs = 100L)
        val broken = valid.copy(accountId = "ytm_broken", cookieHeader = "", sapisid = "")

        val cleaned = YouTubeAccountVaultEngine.sanitizeAndDeduplicate(
            rawAccounts = listOf(olderDup, valid, broken),
            activeAccountId = "ytm_missing"
        )
        assertEquals(1, cleaned.accounts.size)
        assertEquals("A New", cleaned.accounts.first().displayName)
        assertEquals("ytm_a", cleaned.activeAccountId)
    }

    @Test
    fun `validateCredentials rejects incomplete cookies and UserPreferencesRepository persists up to 5 accounts`() = runTest {
        assertTrue(YouTubeAccountVaultEngine.validateCredentials(YouTubeMusicCredentials()).isFailure)
        assertTrue(
            YouTubeAccountVaultEngine.validateCredentials(
                YouTubeMusicCredentials(cookieHeader = "PREF=f1=50000000", sapisid = "fake")
            ).isFailure
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(context)
        repo.clearYouTubeMusicSession()
        val firstId = repo.upsertYouTubeVaultAccount(
            credentials = sampleCreds("r1"),
            account = sampleSession("Repo 1", "r1@gmail.com"),
            activate = true
        ).getOrThrow().accountId
        val secondId = repo.upsertYouTubeVaultAccount(
            credentials = sampleCreds("r2"),
            account = sampleSession("Repo 2", "r2@gmail.com"),
            activate = true
        ).getOrThrow().accountId

        val snap = repo.preferences.first()
        assertEquals(2, snap.youtubeSavedAccounts.size)
        assertEquals(secondId, snap.youtubeActiveAccountId)
        assertEquals("Repo 2", snap.youtubeMusicSession.displayName)

        // Switching restores isolated credentials for Repo 1
        repo.activateYouTubeVaultAccount(firstId)
        val switchedCreds = repo.youtubeCredentials.first()
        assertEquals("sap_r1", switchedCreds.sapisid)
        assertEquals(firstId, repo.preferences.first().youtubeActiveAccountId)

        // Removing Repo 1 promotes Repo 2 cleanly
        val removal = repo.removeYouTubeVaultAccount(firstId)
        assertTrue(removal.removedWasActive)
        assertEquals(secondId, repo.preferences.first().youtubeActiveAccountId)
        assertEquals("sap_r2", repo.youtubeCredentials.first().sapisid)

        // Clean up test store
        repo.removeYouTubeVaultAccount(secondId)
        assertTrue(repo.preferences.first().youtubeSavedAccounts.isEmpty())
    }
}
