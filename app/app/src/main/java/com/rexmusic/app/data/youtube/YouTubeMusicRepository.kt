package com.rexmusic.app.data.youtube

import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.PlaylistDao
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.entity.YouTubePlaylistEntity
import com.rexmusic.app.data.entity.YouTubeTrackCandidateEntity
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.data.entity.toEntity
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.YouTubeAccountLimitException
import com.rexmusic.app.domain.model.YouTubeImportProgress
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import com.rexmusic.app.domain.model.YouTubePlaylist
import com.rexmusic.app.domain.model.YouTubeTrackCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class YouTubeMusicRepository @Inject constructor(
    private val prefsRepo: UserPreferencesRepository,
    private val youtubeDao: YouTubeImportDao,
    private val playlistDao: PlaylistDao,
    private val libraryRepository: LibraryRepository,
    private val okHttpClient: OkHttpClient,
    private val json: Json
) {
    private val _importProgress = MutableStateFlow(YouTubeImportProgress())
    val importProgress: StateFlow<YouTubeImportProgress> = _importProgress.asStateFlow()

    private val _sessionEpoch = MutableStateFlow(0L)
    val sessionEpoch: StateFlow<Long> = _sessionEpoch.asStateFlow()

    private val autoSyncMutex = Mutex()
    private val accountSwitchMutex = Mutex()
    @Volatile
    private var lastAutoSyncAtMs: Long = 0L

    internal var innerTubeBaseUrlOverride: String? = null

    val playlists: Flow<List<YouTubePlaylist>> = youtubeDao.observePlaylists()
        .map { list -> list.map { it.toDomain() } }

    val candidates: Flow<List<YouTubeTrackCandidate>> = youtubeDao.observeCandidates()
        .map { list -> list.map { it.toDomain() } }

    /**
     * Validates captured browser cookies (from WebView Google sign-in OR pasted Chrome/Netscape cookie export)
     * against InnerTube `account/account_menu` (`WEB_REMIX`), saves authenticated identity & SAPISIDHASH
     * signing secrets locally, and returns typed human-readable errors if verification fails.
     */
    suspend fun completeLoginFromBrowserCapture(
        rawCookieInput: String,
        visitorData: String = "",
        clientVersion: String = "",
        dataSyncId: String = "",
        authUserIndex: String = "0"
    ): Result<YouTubeMusicAccountSession> = withContext(Dispatchers.IO) {
        val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(rawCookieInput)
        if (!YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Google session cookies are incomplete. Please finish signing in to YouTube Music and wait until your Home feed loads."
                )
            )
        }

        val normalizedCookie = YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap)
        val sapisid = YouTubeMusicInnerTubeParser.extractPrimarySapisid(cookieMap)
            ?: return@withContext Result.failure(
                IllegalStateException("Missing YouTube Music SAPISID session token. Please try signing in again.")
            )
        val baseCreds = YouTubeMusicCredentials(
            cookieHeader = normalizedCookie,
            sapisid = sapisid,
            visitorData = visitorData.trim(),
            clientVersion = clientVersion.trim().ifBlank { YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION },
            dataSyncId = dataSyncId.trim(),
            pageId = YouTubeMusicInnerTubeParser.extractDelegatedPageId(dataSyncId),
            authUserIndex = authUserIndex.trim().ifBlank { "0" }
        )
        val creds = enrichWebRemixCredentialsIfNeeded(baseCreds)

        val accountInfo = verifyAccountSession(creds).getOrElse { err ->
            return@withContext Result.failure(err)
        }
        verifyLibraryBrowseCapability(creds).getOrElse { err ->
            return@withContext Result.failure(err)
        }

        val candidateAccountId = YouTubeAccountVaultEngine.computeAccountId(
            session = YouTubeMusicAccountSession(
                displayName = accountInfo.displayName,
                handleOrEmail = accountInfo.handleOrEmail,
                authUserIndex = creds.authUserIndex,
                pageId = creds.pageId
            ),
            credentials = creds
        )

        accountSwitchMutex.withLock {
            val currentVault = prefsRepo.getYouTubeVaultState()
            val limitDecision = YouTubeAccountVaultEngine.validateAddOrUpdate(
                existingAccounts = currentVault.accounts,
                candidateAccountId = candidateAccountId
            )
            if (limitDecision is YouTubeAccountVaultEngine.AccountLimitDecision.LimitReached) {
                return@withLock Result.failure(YouTubeAccountLimitException(limitDecision.message))
            }

            val isSwitchingOrNewAccount = currentVault.activeAccountId != candidateAccountId
            val session = YouTubeMusicAccountSession(
                accountId = candidateAccountId,
                isConnected = true,
                isVerified = true,
                needsReauth = false,
                displayName = accountInfo.displayName,
                handleOrEmail = accountInfo.handleOrEmail,
                avatarUrl = accountInfo.avatarUrl,
                authUserIndex = creds.authUserIndex,
                pageId = creds.pageId,
                lastSyncedAtMs = System.currentTimeMillis()
            )
            val saveRes = prefsRepo.upsertYouTubeVaultAccount(
                credentials = creds,
                account = session,
                activate = true
            )
            if (saveRes.isFailure) {
                return@withLock Result.failure(
                    saveRes.exceptionOrNull() ?: IllegalStateException("Failed to save Google account.")
                )
            }

            if (isSwitchingOrNewAccount) {
                // Wipe all previous account playlists, track candidates, synced local YT playlists, and online caches
                // so metadata from an older account never mixes into the newly activated session.
                youtubeDao.deleteAllYouTubeData()
                libraryRepository.removeYouTubeSyncedPlaylists()
                prefsRepo.setYouTubeRoomOwnerAccountId(candidateAccountId)
                _importProgress.value = YouTubeImportProgress()
                clearWebViewCookiesBestEffort()
            } else {
                prefsRepo.setYouTubeRoomOwnerAccountId(candidateAccountId)
            }
            lastAutoSyncAtMs = 0L
            if (isSwitchingOrNewAccount) {
                _sessionEpoch.value += 1L
            }
            Result.success(session)
        }
    }

    suspend fun currentActiveAccountId(): String = withContext(Dispatchers.IO) {
        prefsRepo.getYouTubeVaultState().activeAccountId
    }

    /**
     * Dynamically validates cross-account isolation across all saved Google accounts, preference
     * buckets, and the Room YouTube Music owner tag. Wipes stale/mismatched Room YT tables and
     * notifies observers via `sessionEpoch` if repair was needed.
     */
    suspend fun validateAndReconcileAccountIsolation(): YouTubeSessionIsolationEngine.IsolationAuditReport =
        withContext(Dispatchers.IO) {
            accountSwitchMutex.withLock {
                val hasRoomRows = youtubeDao.getPlaylistsSnapshot().isNotEmpty() ||
                    youtubeDao.getCandidatesSnapshot().isNotEmpty()
                val report = prefsRepo.reconcileYouTubeIsolationState(hasRoomRows = hasRoomRows)
                if (report.needsRoomWipe) {
                    lastAutoSyncAtMs = 0L
                    youtubeDao.deleteAllYouTubeData()
                    libraryRepository.removeYouTubeSyncedPlaylists()
                    prefsRepo.setYouTubeRoomOwnerAccountId(report.activeAccountId)
                    _importProgress.value = YouTubeImportProgress()
                    _sessionEpoch.value += 1L
                }
                report
            }
        }

    private suspend fun isSessionStillCurrent(expectedEpoch: Long, expectedAccountId: String): Boolean {
        if (_sessionEpoch.value != expectedEpoch) return false
        return prefsRepo.getYouTubeVaultState().activeAccountId == expectedAccountId
    }

    suspend fun canAddAnotherAccount(): Boolean = withContext(Dispatchers.IO) {
        YouTubeAccountVaultEngine.canAddAnotherAccount(prefsRepo.getYouTubeVaultState().accounts)
    }

    /**
     * Switches cleanly and atomically to a previously saved Google account slot (`accountId`),
     * wiping the previous account's Room playlists, synced local YT playlists, WebView cookies,
     * and online caches via `sessionEpoch` before verifying and auto-syncing the selected account.
     */
    suspend fun switchToAccount(accountId: String): Result<YouTubeMusicAccountSession> =
        withContext(Dispatchers.IO) {
            accountSwitchMutex.withLock {
                val vault = prefsRepo.getYouTubeVaultState()
                val target = vault.accounts.firstOrNull { it.accountId == accountId }
                    ?: return@withLock Result.failure(
                        IllegalStateException("Selected Google account is no longer saved. Please sign in again.")
                    )
                val validCreds = YouTubeAccountVaultEngine.validateCredentials(target.toCredentials())
                    .getOrElse { err ->
                        prefsRepo.updateYouTubeAccountHealth(accountId, isVerified = false, needsReauth = true)
                        return@withLock Result.failure(err)
                    }

                val wasDifferent = vault.activeAccountId != accountId
                if (wasDifferent) {
                    youtubeDao.deleteAllYouTubeData()
                    libraryRepository.removeYouTubeSyncedPlaylists()
                    _importProgress.value = YouTubeImportProgress()
                    clearWebViewCookiesBestEffort()
                }
                val activated = prefsRepo.activateYouTubeVaultAccount(accountId)
                    ?: return@withLock Result.failure(IllegalStateException("Failed switching Google account."))
                prefsRepo.setYouTubeRoomOwnerAccountId(accountId)
                lastAutoSyncAtMs = 0L
                if (wasDifferent) {
                    _sessionEpoch.value += 1L
                }
                val postSwitchEpoch = _sessionEpoch.value

                // Verify live session health without wiping other accounts or crashing when offline
                val verifyRes = verifyAccountSession(validCreds)
                if (!isSessionStillCurrent(postSwitchEpoch, accountId)) {
                    return@withLock Result.success(activated.toSession())
                }
                verifyRes.onSuccess { info ->
                    val updatedSession = activated.toSession().copy(
                        accountId = accountId,
                        isConnected = true,
                        isVerified = true,
                        needsReauth = false,
                        displayName = info.displayName.ifBlank { activated.displayName },
                        handleOrEmail = info.handleOrEmail.ifBlank { activated.handleOrEmail },
                        avatarUrl = info.avatarUrl ?: activated.avatarUrl
                    )
                    prefsRepo.upsertYouTubeVaultAccount(validCreds, updatedSession, activate = true)
                    return@withLock Result.success(updatedSession)
                }.onFailure { err ->
                    if (isAuthFailureMessage(err.message)) {
                        prefsRepo.updateYouTubeAccountHealth(accountId, isVerified = false, needsReauth = true)
                        return@withLock Result.success(
                            activated.toSession().copy(isVerified = false, needsReauth = true)
                        )
                    }
                }
                Result.success(activated.toSession())
            }
        }

    /**
     * Signs out a single saved Google account (`accountId`). If it was the active account, wipes
     * its synced YouTube tables/caches and automatically activates the most recently used remaining
     * account (if any), keeping every account strictly isolated.
     */
    suspend fun signOutAccount(accountId: String): Result<YouTubeMusicAccountSession?> =
        withContext(Dispatchers.IO) {
            accountSwitchMutex.withLock {
                val removal = prefsRepo.removeYouTubeVaultAccount(accountId)
                if (removal.removedWasActive) {
                    lastAutoSyncAtMs = 0L
                    youtubeDao.deleteAllYouTubeData()
                    libraryRepository.removeYouTubeSyncedPlaylists()
                    _importProgress.value = YouTubeImportProgress()
                    clearWebViewCookiesBestEffort()
                    _sessionEpoch.value += 1L
                }
                Result.success(removal.nextActiveAccount?.toSession())
            }
        }

    /**
     * Automatically verifies that a saved YouTube Music Google account is genuinely logged in
     * and keeps library playlists + Liked Songs synchronized without requiring any manual sync button.
     */
    suspend fun ensureVerifiedAndAutoSync(forceRefresh: Boolean = false): Result<Int> =
        withContext(Dispatchers.IO) {
            autoSyncMutex.withLock {
                validateAndReconcileAccountIsolation()
                val startEpoch = _sessionEpoch.value
                val startAccountId = prefsRepo.getYouTubeVaultState().activeAccountId
                val snapshot = prefsRepo.preferences.first()
                val session = snapshot.youtubeMusicSession
                val creds = prefsRepo.youtubeCredentials.first()
                if (!session.isConnected || creds.cookieHeader.isBlank() || creds.sapisid.isBlank()) {
                    return@withLock Result.success(0)
                }

                val accountInfo = verifyAccountSession(creds).getOrElse { err ->
                    if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                        return@withLock Result.success(0)
                    }
                    if (isAuthFailureMessage(err.message)) {
                        prefsRepo.markYouTubeSessionHealth(isVerified = false, needsReauth = true)
                        _importProgress.value = YouTubeImportProgress(
                            isSyncing = false,
                            statusText = "Account verification failed",
                            lastError = err.message
                        )
                    }
                    return@withLock Result.failure(err)
                }

                if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                    return@withLock Result.success(0)
                }

                prefsRepo.saveYouTubeMusicSession(
                    credentials = creds,
                    account = session.copy(
                        accountId = startAccountId,
                        isConnected = true,
                        isVerified = true,
                        needsReauth = false,
                        displayName = accountInfo.displayName,
                        handleOrEmail = accountInfo.handleOrEmail.ifBlank { session.handleOrEmail },
                        avatarUrl = accountInfo.avatarUrl ?: session.avatarUrl
                    )
                )

                val cachedPlaylists = youtubeDao.getPlaylistsSnapshot()
                val now = System.currentTimeMillis()
                val newestSync = maxOf(lastAutoSyncAtMs, session.lastSyncedAtMs)
                val isFresh = cachedPlaylists.isNotEmpty() &&
                    newestSync > 0L &&
                    (now - newestSync) in 0L until AUTO_SYNC_FRESH_MS

                if (!forceRefresh && isFresh) {
                    rematchAgainstLocalLibrary()
                    if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                        return@withLock Result.success(0)
                    }
                    val totalCachedTracks = cachedPlaylists.sumOf { it.totalTracks }
                    _importProgress.value = YouTubeImportProgress(
                        isSyncing = false,
                        statusText = "Verified & auto-synced • ${cachedPlaylists.size} playlists",
                        completedPlaylists = cachedPlaylists.size,
                        totalPlaylists = cachedPlaylists.size,
                        totalTracksFetched = totalCachedTracks
                    )
                    return@withLock Result.success(totalCachedTracks)
                }

                syncYouTubeMusicLibrary().also { res ->
                    if (res.isSuccess && isSessionStillCurrent(startEpoch, startAccountId)) {
                        lastAutoSyncAtMs = System.currentTimeMillis()
                    }
                }
            }
        }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        accountSwitchMutex.withLock {
            lastAutoSyncAtMs = 0L
            prefsRepo.clearYouTubeMusicSession()
            youtubeDao.deleteAllYouTubeData()
            libraryRepository.removeYouTubeSyncedPlaylists()
            _importProgress.value = YouTubeImportProgress()
            clearWebViewCookiesBestEffort()
            _sessionEpoch.value += 1L
        }
    }

    private fun clearWebViewCookiesBestEffort() {
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching {
                    android.webkit.CookieManager.getInstance().apply {
                        removeSessionCookies(null)
                        removeAllCookies(null)
                        flush()
                    }
                }
            }
        }
    }

    /**
     * Fetches the authenticated user's YouTube Music Liked Songs and Library Playlists cleanly,
     * paginating continuations gently, matching against local library files, and committing an atomic
     * Room snapshot only once all playlists finish loading.
     */
    suspend fun syncYouTubeMusicLibrary(): Result<Int> = withContext(Dispatchers.IO) {
        validateAndReconcileAccountIsolation()
        val startEpoch = _sessionEpoch.value
        val startAccountId = prefsRepo.getYouTubeVaultState().activeAccountId
        val creds = prefsRepo.youtubeCredentials.first()
        if (creds.cookieHeader.isBlank() || creds.sapisid.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("No YouTube Music account connected. Sign in with Google first.")
            )
        }

        _importProgress.value = YouTubeImportProgress(
            isSyncing = true,
            statusText = "Verifying YouTube Music session..."
        )

        return@withContext try {
            val verifiedAccount = verifyAccountSession(creds).getOrElse { err ->
                if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                    return@withContext Result.success(0)
                }
                if (isAuthFailureMessage(err.message)) {
                    prefsRepo.markYouTubeSessionHealth(isVerified = false, needsReauth = true)
                }
                _importProgress.value = YouTubeImportProgress(
                    isSyncing = false,
                    statusText = "Session check failed",
                    lastError = err.message
                )
                return@withContext Result.failure(err)
            }

            if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                return@withContext Result.success(0)
            }

            val currentSession = prefsRepo.preferences.first().youtubeMusicSession
            prefsRepo.saveYouTubeMusicSession(
                credentials = creds,
                account = currentSession.copy(
                    accountId = startAccountId,
                    isConnected = true,
                    isVerified = true,
                    needsReauth = false,
                    displayName = verifiedAccount.displayName,
                    handleOrEmail = verifiedAccount.handleOrEmail.ifBlank { currentSession.handleOrEmail },
                    avatarUrl = verifiedAccount.avatarUrl ?: currentSession.avatarUrl
                )
            )

            _importProgress.value = YouTubeImportProgress(
                isSyncing = true,
                statusText = "Fetching YouTube Music playlists..."
            )

            val discoveredPlaylists = fetchPlaylistDirectory(creds)
            val normalizedList = LinkedHashMap<String, ParsedYouTubePlaylistSummary>()

            // Always put Liked Songs first cleanly
            val discoveredLiked = discoveredPlaylists.firstOrNull { it.isLikedSongs }
            normalizedList[YTM_LIKED_SONGS_ID] = discoveredLiked?.copy(
                browseId = YouTubeMusicInnerTubeParser.LIKED_SONGS_CANONICAL_BROWSE_ID,
                title = "Liked Songs (YT Music)",
                isLikedSongs = true
            ) ?: ParsedYouTubePlaylistSummary(
                browseId = YouTubeMusicInnerTubeParser.LIKED_SONGS_CANONICAL_BROWSE_ID,
                title = "Liked Songs (YT Music)",
                subtitle = "Your YouTube Music Likes",
                isLikedSongs = true
            )

            for (pl in discoveredPlaylists) {
                if (pl.isLikedSongs) continue
                val id = playlistStorageId(pl.browseId)
                normalizedList.putIfAbsent(id, pl)
            }

            val totalPlaylists = normalizedList.size
            val localTracks = libraryRepository.allTracks.first()
            val completedCounter = AtomicInteger(0)
            val fetchedTracksCounter = AtomicInteger(0)
            val matchedCounter = AtomicInteger(0)
            val readyCounter = AtomicInteger(0)
            val failedCounter = AtomicInteger(0)
            val lastErrorRef = AtomicReference<String?>(null)
            val semaphore = Semaphore(PARALLEL_PLAYLIST_CONCURRENCY)

            val entries = normalizedList.entries.toList()
            val syncedPairs = coroutineScope {
                entries.map { (storageId, summary) ->
                    async {
                        semaphore.withPermit {
                            val tracksResult = if (summary.isLikedSongs) {
                                fetchLikedSongsTracksWithFallback(creds)
                            } else {
                                fetchPlaylistTracks(creds, summary.browseId)
                            }
                            val rawItems = tracksResult.getOrElse { err ->
                                failedCounter.incrementAndGet()
                                lastErrorRef.set("${summary.title}: ${err.message ?: "Failed to load"}")
                                emptyList()
                            }

                            var matchedInPlaylist = 0
                            var readyInPlaylist = 0
                            val candidatesInPlaylist = rawItems.mapIndexed { index, item ->
                                val probe = SpotifyTrackCandidate(
                                    spotifyTrackId = item.videoId,
                                    playlistSpotifyId = storageId,
                                    positionInPlaylist = index,
                                    title = item.title,
                                    artist = item.artist,
                                    album = item.album,
                                    durationMs = item.durationMs,
                                    artworkUrl = item.artworkUrl
                                )
                                val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(probe, localTracks)
                                if (eval.matchedTrack != null) {
                                    matchedInPlaylist++
                                } else {
                                    readyInPlaylist++
                                }
                                YouTubeTrackCandidate(
                                    id = "${storageId}_${item.videoId}_$index",
                                    videoId = item.videoId,
                                    playlistId = storageId,
                                    positionInPlaylist = index,
                                    title = item.title,
                                    artist = item.artist,
                                    album = item.album,
                                    durationMs = item.durationMs,
                                    artworkUrl = item.artworkUrl,
                                    matchedLocalTrackId = eval.matchedTrack?.id,
                                    matchStatus = eval.status,
                                    matchConfidence = eval.confidence,
                                    matchNotes = eval.notes,
                                    selectedForDownload = false
                                ).toEntity()
                            }

                            val playlistArt = summary.artworkUrl
                                ?: candidatesInPlaylist.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
                            val plEntity = YouTubePlaylist(
                                youtubePlaylistId = storageId,
                                browseId = summary.browseId,
                                title = summary.title,
                                subtitle = summary.subtitle,
                                artworkUrl = playlistArt,
                                totalTracks = if (candidatesInPlaylist.isNotEmpty()) candidatesInPlaylist.size else summary.trackCountHint,
                                importedTracks = matchedInPlaylist,
                                selectedForImport = false,
                                isLikedSongs = summary.isLikedSongs,
                                lastSyncedAtMs = System.currentTimeMillis()
                            ).toEntity()

                            matchedCounter.addAndGet(matchedInPlaylist)
                            readyCounter.addAndGet(readyInPlaylist)
                            fetchedTracksCounter.addAndGet(candidatesInPlaylist.size)
                            val done = completedCounter.incrementAndGet()
                            if (isSessionStillCurrent(startEpoch, startAccountId)) {
                                _importProgress.value = _importProgress.value.copy(
                                    statusText = "Synced \"${summary.title}\" ($done/$totalPlaylists)",
                                    completedPlaylists = done,
                                    totalPlaylists = totalPlaylists,
                                    totalTracksFetched = fetchedTracksCounter.get()
                                )
                            }
                            plEntity to candidatesInPlaylist
                        }
                    }
                }.awaitAll()
            }

            // Fence against account switch / sign-out occurring mid-sync so older account data never leaks into Room!
            if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                return@withContext Result.success(0)
            }

            val stagedPlaylists = syncedPairs.map { it.first }
            val stagedCandidates = syncedPairs.flatMap { it.second }
            val totalFetchedTracks = fetchedTracksCounter.get()
            val matchedCount = matchedCounter.get()
            val readyCount = readyCounter.get()
            val failedPlaylists = failedCounter.get()
            val lastPlaylistError = lastErrorRef.get()

            // Atomic database replacement prevents list flicker while importing
            youtubeDao.replaceSyncedLibrarySnapshot(stagedPlaylists, stagedCandidates)
            prefsRepo.setYouTubeRoomOwnerAccountId(startAccountId)

            // Only sync non-Liked YT playlists locally when matched tracks exist on device;
            // Liked Songs stay unified directly inside Library without duplicating or cluttering local playlists.
            for (pl in stagedPlaylists) {
                if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                    return@withContext Result.success(0)
                }
                if (!pl.isLikedSongs) {
                    syncLocalPlaylistOrdering(
                        youtubePlaylistId = pl.youtubePlaylistId,
                        playlistName = pl.title,
                        description = pl.subtitle,
                        artworkUrl = pl.artworkUrl,
                        createIfEmpty = false
                    )
                }
            }

            if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                return@withContext Result.success(0)
            }

            prefsRepo.updateYouTubeSyncTimestamp(System.currentTimeMillis())

            val summaryMsg = buildString {
                append("Synced $totalFetchedTracks tracks across ${stagedPlaylists.size} playlists")
                if (failedPlaylists > 0) append(" ($failedPlaylists failed)")
            }
            _importProgress.value = YouTubeImportProgress(
                isSyncing = false,
                statusText = summaryMsg,
                completedPlaylists = stagedPlaylists.size,
                totalPlaylists = totalPlaylists,
                totalTracksFetched = totalFetchedTracks,
                matchedLocalCount = matchedCount,
                readyToDownloadCount = readyCount,
                failedCount = failedPlaylists,
                lastError = lastPlaylistError
            )
            Result.success(totalFetchedTracks)
        } catch (t: Throwable) {
            if (!isSessionStillCurrent(startEpoch, startAccountId)) {
                return@withContext Result.success(0)
            }
            val friendly = friendlyYouTubeThrowable("YouTube Music sync", t)
            _importProgress.value = _importProgress.value.copy(
                isSyncing = false,
                statusText = "Sync interrupted",
                lastError = friendly
            )
            Result.failure(IllegalStateException(friendly, t))
        }
    }

    suspend fun rematchAgainstLocalLibrary() = withContext(Dispatchers.IO) {
        val startEpoch = _sessionEpoch.value
        val startAccountId = prefsRepo.getYouTubeVaultState().activeAccountId
        val localTracks = libraryRepository.allTracks.first()
        val playlistsList = youtubeDao.getPlaylistsSnapshot()
        for (pl in playlistsList) {
            if (!isSessionStillCurrent(startEpoch, startAccountId)) return@withContext
            val cands = youtubeDao.getCandidatesForPlaylistSnapshot(pl.youtubePlaylistId)
            var matchedInPl = 0
            for (cand in cands) {
                val probe = SpotifyTrackCandidate(
                    spotifyTrackId = cand.videoId,
                    playlistSpotifyId = cand.playlistId,
                    positionInPlaylist = cand.positionInPlaylist,
                    title = cand.title,
                    artist = cand.artist,
                    album = cand.album,
                    durationMs = cand.durationMs,
                    artworkUrl = cand.artworkUrl
                )
                val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(probe, localTracks)
                if (eval.matchedTrack != null) {
                    matchedInPl++
                    youtubeDao.updateMatchResult(
                        candidateId = cand.id,
                        trackId = eval.matchedTrack.id,
                        status = eval.status.name,
                        confidence = eval.confidence,
                        notes = eval.notes
                    )
                }
            }
            if (matchedInPl != pl.importedTracks) {
                youtubeDao.upsertPlaylists(listOf(pl.copy(importedTracks = matchedInPl)))
            }
            syncLocalPlaylistOrdering(pl.youtubePlaylistId, pl.title, pl.subtitle, pl.artworkUrl)
        }
    }

    suspend fun setPlaylistSelected(playlistId: String, selected: Boolean) {
        youtubeDao.setPlaylistSelection(playlistId, selected)
    }

    suspend fun setAllPlaylistsSelected(selected: Boolean) {
        youtubeDao.setAllPlaylistsSelection(selected)
    }

    suspend fun setCandidateSelected(candidateId: String, selected: Boolean) {
        youtubeDao.setCandidateSelection(candidateId, selected)
    }

    suspend fun setCandidatesSelectedForPlaylist(playlistId: String?, selected: Boolean) {
        if (playlistId.isNullOrBlank()) {
            youtubeDao.setAllCandidatesSelection(selected)
        } else {
            youtubeDao.setCandidatesSelectionForPlaylist(playlistId, selected)
        }
    }

    suspend fun syncLocalPlaylistOrdering(
        youtubePlaylistId: String,
        playlistName: String,
        description: String = "",
        artworkUrl: String? = null,
        createIfEmpty: Boolean = false
    ) {
        if (youtubePlaylistId == YTM_LIKED_SONGS_ID) {
            // Liked Songs from YTM merge directly into native Favorites rather than duplicating a custom playlist.
            playlistDao.getBySpotifyId(youtubePlaylistId)?.let { playlistDao.deletePlaylist(it.id) }
            return
        }

        val cands = youtubeDao.getCandidatesForPlaylistSnapshot(youtubePlaylistId)
        val matchedTrackIds = cands
            .sortedBy { it.positionInPlaylist }
            .mapNotNull { it.matchedLocalTrackId }
            .distinct()
        if (matchedTrackIds.isEmpty() && !createIfEmpty) return

        val existingLocal = playlistDao.getBySpotifyId(youtubePlaylistId)
        val resolvedArt = artworkUrl?.takeIf { it.isNotBlank() }
            ?: youtubeDao.getPlaylist(youtubePlaylistId)?.artworkUrl?.takeIf { it.isNotBlank() }
            ?: existingLocal?.artworkUri
        val localPlaylistId = existingLocal?.id ?: libraryRepository.createPlaylist(
            name = playlistName,
            description = description,
            spotifyId = youtubePlaylistId,
            artworkUri = resolvedArt
        )
        if (!resolvedArt.isNullOrBlank() && existingLocal != null && existingLocal.artworkUri.isNullOrBlank()) {
            playlistDao.updatePlaylistArtwork(localPlaylistId, resolvedArt)
        }
        if (matchedTrackIds.isNotEmpty()) {
            libraryRepository.replacePlaylistTracks(localPlaylistId, matchedTrackIds)
        }
    }

    private suspend fun verifyAccountSession(creds: YouTubeMusicCredentials): Result<ParsedYouTubeAccountInfo> {
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
        }
        val responseJson = executeInnerTubePost("account/account_menu", creds, body).getOrElse {
            return Result.failure(it)
        }
        val parsed = YouTubeMusicInnerTubeParser.parseAccountMenu(responseJson)
        if (parsed != null) return Result.success(parsed)

        return if (YouTubeMusicInnerTubeParser.isSignInChallengeResponse(responseJson)) {
            Result.failure(
                IllegalStateException("Google session expired or signed out. Tap Sign In / Reconnect Google to refresh.")
            )
        } else {
            Result.failure(
                IllegalStateException("Could not verify YouTube Music account profile. Please reconnect your Google account.")
            )
        }
    }

    private suspend fun verifyLibraryBrowseCapability(creds: YouTubeMusicCredentials): Result<Unit> {
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("browseId", "FEmusic_liked_playlists")
        }
        val responseJson = executeInnerTubePost("browse", creds, body).getOrElse { err ->
            return Result.failure(err)
        }
        if (YouTubeMusicInnerTubeParser.isSignInChallengeResponse(responseJson)) {
            return Result.failure(
                IllegalStateException("Google account is not authorized for YouTube Music library access yet. Finish signing in or switch account.")
            )
        }
        return Result.success(Unit)
    }

    private fun enrichWebRemixCredentialsIfNeeded(creds: YouTubeMusicCredentials): YouTubeMusicCredentials {
        if (innerTubeBaseUrlOverride != null) return creds
        if (creds.visitorData.isNotBlank() && creds.dataSyncId.isNotBlank()) return creds
        return runCatching {
            val noRedirectClient = okHttpClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            val req = Request.Builder()
                .url("${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/")
                .header("Cookie", creds.cookieHeader)
                .header("User-Agent", ANDROID_MOBILE_CHROME_UA)
                .header("Accept", "text/html")
                .build()
            noRedirectClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return creds
                val html = resp.body.string()
                val parsed = YouTubeMusicInnerTubeParser.parseWebRemixConfigFromHtml(html)
                val nextDataSync = creds.dataSyncId.ifBlank { parsed.dataSyncId }
                creds.copy(
                    clientVersion = parsed.clientVersion.ifBlank { creds.clientVersion },
                    visitorData = creds.visitorData.ifBlank { parsed.visitorData },
                    dataSyncId = nextDataSync,
                    pageId = creds.pageId.ifBlank { YouTubeMusicInnerTubeParser.extractDelegatedPageId(nextDataSync) },
                    authUserIndex = creds.authUserIndex.takeIf { it.isNotBlank() && it != "0" }
                        ?: parsed.authUserIndex
                )
            }
        }.getOrDefault(creds)
    }

    private fun isAuthFailureMessage(message: String?): Boolean {
        val m = message?.lowercase().orEmpty()
        return "expired" in m || "401" in m || "403" in m || "rejected" in m || "signed out" in m || "reconnect" in m || "authorized" in m
    }

    private suspend fun fetchPlaylistDirectory(creds: YouTubeMusicCredentials): List<ParsedYouTubePlaylistSummary> {
        val collected = LinkedHashMap<String, ParsedYouTubePlaylistSummary>()

        // Primary endpoint: FEmusic_liked_playlists
        fetchPagedDirectoryBrowse(creds, "FEmusic_liked_playlists").forEach {
            collected.putIfAbsent(it.browseId, it)
        }

        // Secondary fallback: FEmusic_library_landing when primary directory has few items
        if (collected.size <= 1) {
            delay(PAGE_PACING_MS)
            fetchPagedDirectoryBrowse(creds, "FEmusic_library_landing").forEach {
                collected.putIfAbsent(it.browseId, it)
            }
        }
        return collected.values.toList()
    }

    private suspend fun fetchPagedDirectoryBrowse(
        creds: YouTubeMusicCredentials,
        initialBrowseId: String
    ): List<ParsedYouTubePlaylistSummary> {
        val list = mutableListOf<ParsedYouTubePlaylistSummary>()
        var continuation: String? = null
        var page = 0

        while (page < MAX_PLAYLIST_PAGES) {
            val payload = buildJsonObject {
                put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
                if (continuation == null) {
                    put("browseId", initialBrowseId)
                }
            }
            val endpoint = if (continuation == null) {
                "browse"
            } else {
                "browse?continuation=${java.net.URLEncoder.encode(continuation, "UTF-8")}&ctoken=${java.net.URLEncoder.encode(continuation, "UTF-8")}&type=next"
            }
            val root = executeInnerTubePost(endpoint, creds, payload).getOrNull() ?: break
            val parsed = YouTubeMusicInnerTubeParser.parsePlaylistDirectoryPage(root)
            list.addAll(parsed.playlists)
            continuation = parsed.nextContinuationToken?.takeIf { it.isNotBlank() && parsed.playlists.isNotEmpty() }
            if (continuation == null) break
            page++
            delay(PAGE_PACING_MS)
        }
        return list
    }

    private suspend fun fetchLikedSongsTracksWithFallback(creds: YouTubeMusicCredentials): Result<List<ParsedYouTubeTrackItem>> {
        val lmAttempt = fetchPlaylistTracks(creds, YouTubeMusicInnerTubeParser.LIKED_SONGS_CANONICAL_BROWSE_ID)
        val lmTracks = lmAttempt.getOrNull().orEmpty()
        if (lmTracks.isNotEmpty()) {
            return Result.success(lmTracks)
        }
        val legacyAttempt = fetchPlaylistTracks(creds, "FEmusic_liked_videos")
        val legacyTracks = legacyAttempt.getOrNull().orEmpty()
        return if (legacyTracks.isNotEmpty()) {
            Result.success(legacyTracks)
        } else {
            lmAttempt.takeIf { it.isFailure } ?: legacyAttempt
        }
    }

    private suspend fun fetchPlaylistTracks(
        creds: YouTubeMusicCredentials,
        browseId: String
    ): Result<List<ParsedYouTubeTrackItem>> {
        val tracks = mutableListOf<ParsedYouTubeTrackItem>()
        val seenPositions = HashSet<String>()
        var continuation: String? = null
        var page = 0

        while (page < MAX_TRACK_PAGES) {
            val payload = buildJsonObject {
                put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
                if (continuation == null) {
                    put("browseId", browseId)
                }
            }
            val endpoint = if (continuation == null) {
                "browse"
            } else {
                "browse?continuation=${java.net.URLEncoder.encode(continuation, "UTF-8")}&ctoken=${java.net.URLEncoder.encode(continuation, "UTF-8")}&type=next"
            }
            val root = executeInnerTubePost(endpoint, creds, payload).getOrElse { err ->
                return if (tracks.isNotEmpty()) Result.success(tracks) else Result.failure(err)
            }
            val parsedPage = YouTubeMusicInnerTubeParser.parsePlaylistTracksPage(root)
            var addedThisPage = 0
            for (item in parsedPage.items) {
                val dedupKey = "${item.videoId}|${item.title.lowercase()}"
                if (seenPositions.add(dedupKey)) {
                    tracks.add(item)
                    addedThisPage++
                }
            }
            val nextToken = parsedPage.nextContinuationToken
            if (nextToken.isNullOrBlank() || addedThisPage == 0) break
            continuation = nextToken
            page++
            delay(PAGE_PACING_MS)
        }
        return Result.success(tracks)
    }

    internal suspend fun currentCredentialsOrDefault(): YouTubeMusicCredentials =
        prefsRepo.youtubeCredentials.first()

    internal suspend fun isShareListeningActivityEnabled(): Boolean =
        prefsRepo.preferences.first().shareListeningActivity

    /**
     * Synchronizes a Liked / Unliked track cleanly with the user's YouTube Music account (`like/like` or
     * `like/removelike`, matching `sigma67/ytmusicapi.rate_song`) and updates local `ytm_liked_songs` cache.
     */
    suspend fun rateTrack(
        videoId: String,
        liked: Boolean,
        title: String = "",
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
        artworkUrl: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Track has no YouTube ID to sync."))
        }
        val creds = prefsRepo.youtubeCredentials.first()
        val session = prefsRepo.preferences.first().youtubeMusicSession
        if (!session.isConnected || creds.cookieHeader.isBlank() || creds.sapisid.isBlank()) {
            return@withContext Result.success(false)
        }

        val endpoint = if (liked) "like/like" else "like/removelike"
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("target", buildJsonObject { put("videoId", cleanId) })
        }
        val postRes = executeInnerTubePost(endpoint, creds, body, allowPublicFallback = false)
        if (postRes.isFailure) {
            return@withContext Result.failure(postRes.exceptionOrNull() ?: IllegalStateException("Failed to sync Like with YouTube Music."))
        }

        // Mirror immediately inside Room `ytm_liked_songs` so Liked Songs playlist reflects change instantly
        runCatching {
            val existingLikedPl = youtubeDao.getPlaylist(YTM_LIKED_SONGS_ID)
            if (existingLikedPl == null) {
                youtubeDao.upsertPlaylists(
                    listOf(
                        YouTubePlaylistEntity(
                            youtubePlaylistId = YTM_LIKED_SONGS_ID,
                            browseId = YouTubeMusicInnerTubeParser.LIKED_SONGS_CANONICAL_BROWSE_ID,
                            title = "Liked Songs (YT Music)",
                            subtitle = "Your YouTube Music Likes",
                            totalTracks = if (liked) 1 else 0,
                            isLikedSongs = true,
                            lastSyncedAtMs = System.currentTimeMillis()
                        )
                    )
                )
            }
            if (liked) {
                val existing = youtubeDao.getCandidatesForPlaylistSnapshot(YTM_LIKED_SONGS_ID)
                val normTargetKey = com.rexmusic.app.domain.library.LikedStateSyncEngine.buildNormalizedKey(title, artist)
                val alreadyPresent = existing.any { cand ->
                    cand.videoId == cleanId ||
                        (normTargetKey.isNotBlank() &&
                            com.rexmusic.app.domain.library.LikedStateSyncEngine.buildNormalizedKey(cand.title, cand.artist) == normTargetKey &&
                            (durationMs <= 0L || cand.durationMs <= 0L || kotlin.math.abs(cand.durationMs - durationMs) <= 8_000L))
                }
                if (!alreadyPresent) {
                    val minPos = existing.minOfOrNull { it.positionInPlaylist } ?: 0
                    val entity = YouTubeTrackCandidate(
                        id = "${YTM_LIKED_SONGS_ID}_${cleanId}_0",
                        videoId = cleanId,
                        playlistId = YTM_LIKED_SONGS_ID,
                        positionInPlaylist = minPos - 1,
                        title = title.ifBlank { "Liked Track" },
                        artist = artist.ifBlank { "YouTube Music" },
                        album = album,
                        durationMs = durationMs,
                        artworkUrl = artworkUrl,
                        matchStatus = MatchStatus.READY_TO_DOWNLOAD
                    ).toEntity()
                    youtubeDao.upsertCandidates(listOf(entity))
                }
            } else {
                youtubeDao.deleteCandidateFromPlaylist(YTM_LIKED_SONGS_ID, cleanId)
            }
            val updatedCount = youtubeDao.getVideoIdsForPlaylistSnapshot(YTM_LIKED_SONGS_ID).size
            youtubeDao.updatePlaylistTrackCount(YTM_LIKED_SONGS_ID, updatedCount, System.currentTimeMillis())
        }

        Result.success(true)
    }

    suspend fun ratePlaylistOrAlbum(
        playlistOrAlbumId: String,
        liked: Boolean
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val cleanId = playlistOrAlbumId.trim().removePrefix("VL")
        if (cleanId.isBlank()) return@withContext Result.success(false)
        val creds = prefsRepo.youtubeCredentials.first()
        val session = prefsRepo.preferences.first().youtubeMusicSession
        if (!session.isConnected || creds.cookieHeader.isBlank() || creds.sapisid.isBlank()) {
            return@withContext Result.success(false)
        }
        val endpoint = if (liked) "like/like" else "like/removelike"
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("target", buildJsonObject { put("playlistId", cleanId) })
        }
        executeInnerTubePost(endpoint, creds, body, allowPublicFallback = false).map { true }
    }

    /**
     * Subscribes or unsubscribes an artist channel (`subscription/subscribe` or `subscription/unsubscribe`,
     * matching `sigma67/ytmusicapi.subscribe_artists`), gracefully no-oping remotely when guest/offline.
     */
    suspend fun subscribeToChannel(
        channelId: String,
        subscribe: Boolean
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val cleanId = YouTubeMusicOnlineParser.canonicalArtistBrowseId(channelId) ?: channelId.trim()
        if (!cleanId.startsWith("UC")) {
            return@withContext Result.success(false)
        }
        val creds = prefsRepo.youtubeCredentials.first()
        val session = prefsRepo.preferences.first().youtubeMusicSession
        if (!session.isConnected || creds.cookieHeader.isBlank() || creds.sapisid.isBlank()) {
            return@withContext Result.success(false)
        }
        val endpoint = if (subscribe) "subscription/subscribe" else "subscription/unsubscribe"
        val body = buildJsonObject {
            put("context", YouTubeMusicInnerTubeParser.buildInnerTubeContext(creds.clientVersion, creds.visitorData))
            put("channelIds", buildJsonArray { add(cleanId) })
        }
        executeInnerTubePost(endpoint, creds, body, allowPublicFallback = false).map { true }
    }

    internal suspend fun executeInnerTubePost(
        endpointWithQuery: String,
        creds: YouTubeMusicCredentials,
        bodyJson: JsonObject,
        allowPublicFallback: Boolean = false
    ): Result<JsonObject> {
        val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(creds.cookieHeader)
        var attempt = 0
        while (true) {
            val authHeader = YouTubeMusicInnerTubeParser.buildAuthorizationHeader(cookieMap)
            if (authHeader == null && !allowPublicFallback) {
                return Result.failure(
                    IllegalStateException("Missing SAPISID token for YouTube Music. Please reconnect your Google account.")
                )
            }
            val separator = if ('?' in endpointWithQuery) '&' else '?'
            val baseOrigin = innerTubeBaseUrlOverride?.trimEnd('/') ?: YouTubeMusicInnerTubeParser.YTM_ORIGIN
            val url = "${baseOrigin}/youtubei/v1/${endpointWithQuery}${separator}prettyPrint=false"

            val requestBuilder = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
                .header("Referer", "${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/")
                .header("X-Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
                .header("X-Youtube-Client-Name", "67")
                .header(
                    "X-Youtube-Client-Version",
                    creds.clientVersion.ifBlank { YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION }
                )
                .header("User-Agent", ANDROID_MOBILE_CHROME_UA)
                .header("Accept", "application/json")

            if (authHeader != null && creds.cookieHeader.isNotBlank()) {
                requestBuilder
                    .header("Authorization", authHeader)
                    .header("Cookie", creds.cookieHeader)
                    .header("X-Goog-AuthUser", creds.authUserIndex.ifBlank { "0" })
            }
            if (creds.pageId.isNotBlank()) {
                requestBuilder.header("X-Goog-PageId", creds.pageId)
            }
            if (creds.visitorData.isNotBlank()) {
                requestBuilder.header("X-Goog-Visitor-Id", creds.visitorData)
            }

            try {
                okHttpClient.newCall(requestBuilder.build()).execute().use { resp ->
                    if (resp.code == 429 && attempt < 3) {
                        val backoffMs = (2000L shl attempt)
                        attempt++
                        delay(backoffMs)
                        return@use null
                    }
                    if (resp.code == 401 || resp.code == 403) {
                        return Result.failure(
                            IllegalStateException(
                                "Google/YouTube Music session expired or rejected (HTTP ${resp.code}). Tap Reconnect Google to refresh."
                            )
                        )
                    }
                    if (!resp.isSuccessful) {
                        return Result.failure(
                            IllegalStateException("YouTube Music server returned HTTP ${resp.code}. Please try again.")
                        )
                    }
                    val raw = resp.body.string()
                    if (raw.isBlank()) {
                        return Result.failure(IllegalStateException("Empty response from YouTube Music."))
                    }
                    val parsed = json.parseToJsonElement(raw).jsonObject
                    return Result.success(parsed)
                }
            } catch (t: Throwable) {
                return Result.failure(IllegalStateException(friendlyYouTubeThrowable("YouTube Music request", t), t))
            }
        }
    }

    private fun friendlyYouTubeThrowable(action: String, t: Throwable): String = when (t) {
        is UnknownHostException, is ConnectException ->
            "$action failed: no internet connection. Check Wi-Fi or mobile data."
        is SocketTimeoutException ->
            "$action timed out waiting for YouTube Music. Please retry."
        else -> t.message?.takeIf { it.isNotBlank() } ?: "$action failed unexpectedly."
    }

    companion object {
        const val YTM_LIKED_SONGS_ID = "ytm_liked_songs"
        private const val PARALLEL_PLAYLIST_CONCURRENCY = 5
        private const val AUTO_SYNC_FRESH_MS = 8L * 60L * 1000L
        private const val MAX_PLAYLIST_PAGES = 12
        private const val MAX_TRACK_PAGES = 20
        private const val PAGE_PACING_MS = 180L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ANDROID_MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun playlistStorageId(browseId: String): String {
            val clean = browseId.trim()
            return if (clean == "VLLM" || clean == "LM" || clean == "FEmusic_liked_videos") {
                YTM_LIKED_SONGS_ID
            } else {
                "ytm_pl_${clean.removePrefix("VL")}"
            }
        }
    }
}
