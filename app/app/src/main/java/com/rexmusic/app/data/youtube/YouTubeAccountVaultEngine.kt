package com.rexmusic.app.data.youtube

import com.rexmusic.app.domain.model.YouTubeAccountSummary
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Validation, serialization, and strict isolation engine for up to [MAX_ACCOUNTS] saved
 * Google / YouTube Music accounts.
 *
 * Guarantees:
 * - Deterministic SHA-256 `accountId` keyed on normalized identity (`handleOrEmail` + optional
 *   delegated Brand Account `pageId`), so re-authenticating an expired account updates its own
 *   slot even when Google rotates `SAPISID` cookies.
 * - Strict `MAX_ACCOUNTS = 5` cap preventing silent overwrites or merged cookies.
 * - Fault-tolerant JSON decoding and automatic deduplication / dangling-pointer repair.
 * - UI-safe projection ([YouTubeAccountSummary]) that never exposes cookies or `sapisid`.
 */
object YouTubeAccountVaultEngine {

    const val MAX_ACCOUNTS = 5

    const val LIMIT_REACHED_MESSAGE =
        "Maximum of 5 Google accounts saved. Please sign out one account in Switch Accounts before adding another."

    private val vaultJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Serializable
    data class StoredYouTubeAccount(
        val accountId: String,
        val displayName: String = "",
        val handleOrEmail: String = "",
        val avatarUrl: String? = null,
        val authUserIndex: String = "0",
        val pageId: String = "",
        val lastSyncedAtMs: Long = 0L,
        val isVerified: Boolean = true,
        val needsReauth: Boolean = false,
        val cookieHeader: String = "",
        val sapisid: String = "",
        val visitorData: String = "",
        val clientVersion: String = "",
        val dataSyncId: String = "",
        val addedAtMs: Long = 0L,
        val lastUsedAtMs: Long = 0L
    ) {
        fun toSession(): YouTubeMusicAccountSession = YouTubeMusicAccountSession(
            accountId = accountId,
            isConnected = cookieHeader.isNotBlank() && sapisid.isNotBlank(),
            isVerified = isVerified,
            needsReauth = needsReauth,
            displayName = displayName,
            handleOrEmail = handleOrEmail,
            avatarUrl = avatarUrl,
            authUserIndex = authUserIndex.ifBlank { "0" },
            pageId = pageId,
            lastSyncedAtMs = lastSyncedAtMs
        )

        fun toCredentials(): YouTubeMusicCredentials = YouTubeMusicCredentials(
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            visitorData = visitorData,
            clientVersion = clientVersion,
            dataSyncId = dataSyncId,
            pageId = pageId,
            authUserIndex = authUserIndex.ifBlank { "0" }
        )

        fun toSummary(): YouTubeAccountSummary = YouTubeAccountSummary(
            accountId = accountId,
            session = toSession(),
            addedAtMs = addedAtMs,
            lastUsedAtMs = lastUsedAtMs
        )
    }

    sealed class AccountLimitDecision {
        data class AllowedUpdateExisting(val accountId: String) : AccountLimitDecision()
        data class AllowedAddNew(val remainingSlotsAfterAdd: Int) : AccountLimitDecision()
        data class LimitReached(val message: String) : AccountLimitDecision()
    }

    data class VaultState(
        val accounts: List<StoredYouTubeAccount>,
        val activeAccountId: String
    ) {
        val activeAccount: StoredYouTubeAccount?
            get() = accounts.firstOrNull { it.accountId == activeAccountId }

        fun toSummaries(): List<YouTubeAccountSummary> =
            accounts.sortedByDescending { it.lastUsedAtMs }.map { it.toSummary() }
    }

    data class RemovalResult(
        val updatedVault: VaultState,
        val removedWasActive: Boolean,
        val nextActiveAccount: StoredYouTubeAccount?
    )

    fun computeAccountId(
        session: YouTubeMusicAccountSession,
        credentials: YouTubeMusicCredentials
    ): String {
        val handle = session.handleOrEmail.trim().lowercase()
        val pageId = credentials.pageId.ifBlank { session.pageId }.trim().lowercase()
        val display = session.displayName.trim().lowercase()
        val authIdx = credentials.authUserIndex.ifBlank { session.authUserIndex }.trim().ifBlank { "0" }

        val canonicalIdentity = when {
            handle.isNotBlank() && pageId.isNotBlank() -> "handle:$handle|page:$pageId"
            handle.isNotBlank() -> "handle:$handle"
            pageId.isNotBlank() -> "page:$pageId|name:$display"
            display.isNotBlank() -> "name:$display|idx:$authIdx"
            else -> "sapisid:${credentials.sapisid.trim()}"
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonicalIdentity.toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return "ytm_$hex"
    }

    fun validateCredentials(creds: YouTubeMusicCredentials): Result<YouTubeMusicCredentials> {
        val cookieHeader = creds.cookieHeader.trim()
        val sapisid = creds.sapisid.trim()
        if (cookieHeader.isBlank()) {
            return Result.failure(IllegalStateException("Saved Google session is missing cookies. Please reconnect this account."))
        }
        val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(cookieHeader)
        if (!YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)) {
            return Result.failure(IllegalStateException("Saved Google session cookies are incomplete or expired. Please reconnect."))
        }
        val resolvedSapisid = sapisid.ifBlank {
            YouTubeMusicInnerTubeParser.extractPrimarySapisid(cookieMap).orEmpty()
        }
        if (resolvedSapisid.isBlank()) {
            return Result.failure(IllegalStateException("Saved Google session is missing its SAPISID token. Please reconnect."))
        }
        return Result.success(
            creds.copy(
                cookieHeader = YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap),
                sapisid = resolvedSapisid,
                visitorData = creds.visitorData.trim(),
                clientVersion = creds.clientVersion.trim().ifBlank { YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION },
                dataSyncId = creds.dataSyncId.trim(),
                pageId = creds.pageId.trim(),
                authUserIndex = creds.authUserIndex.trim().ifBlank { "0" }
            )
        )
    }

    fun validateAddOrUpdate(
        existingAccounts: List<StoredYouTubeAccount>,
        candidateAccountId: String
    ): AccountLimitDecision {
        val clean = sanitizeAndDeduplicate(existingAccounts, "").accounts
        if (clean.any { it.accountId == candidateAccountId }) {
            return AccountLimitDecision.AllowedUpdateExisting(candidateAccountId)
        }
        return if (clean.size < MAX_ACCOUNTS) {
            AccountLimitDecision.AllowedAddNew(remainingSlotsAfterAdd = (MAX_ACCOUNTS - clean.size - 1).coerceAtLeast(0))
        } else {
            AccountLimitDecision.LimitReached(LIMIT_REACHED_MESSAGE)
        }
    }

    fun canAddAnotherAccount(existingAccounts: List<StoredYouTubeAccount>): Boolean =
        sanitizeAndDeduplicate(existingAccounts, "").accounts.size < MAX_ACCOUNTS

    fun sanitizeAndDeduplicate(
        rawAccounts: List<StoredYouTubeAccount>,
        activeAccountId: String
    ): VaultState {
        val dedup = LinkedHashMap<String, StoredYouTubeAccount>()
        for (acct in rawAccounts) {
            if (acct.accountId.isBlank()) continue
            if (acct.cookieHeader.isBlank() || acct.sapisid.isBlank()) continue
            val existing = dedup[acct.accountId]
            if (existing == null || acct.lastUsedAtMs >= existing.lastUsedAtMs) {
                dedup[acct.accountId] = acct
            }
        }
        val capped = dedup.values
            .sortedByDescending { it.lastUsedAtMs }
            .take(MAX_ACCOUNTS)
        val resolvedActive = when {
            activeAccountId.isNotBlank() && capped.any { it.accountId == activeAccountId } -> activeAccountId
            capped.isNotEmpty() -> capped.first().accountId
            else -> ""
        }
        return VaultState(accounts = capped, activeAccountId = resolvedActive)
    }

    fun upsertAccount(
        current: VaultState,
        session: YouTubeMusicAccountSession,
        credentials: YouTubeMusicCredentials,
        activate: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): Result<Pair<VaultState, StoredYouTubeAccount>> {
        val validCreds = validateCredentials(credentials).getOrElse { return Result.failure(it) }
        val accountId = session.accountId.ifBlank { computeAccountId(session, validCreds) }
        val decision = validateAddOrUpdate(current.accounts, accountId)
        if (decision is AccountLimitDecision.LimitReached) {
            return Result.failure(com.rexmusic.app.domain.model.YouTubeAccountLimitException(decision.message))
        }

        val existing = current.accounts.firstOrNull { it.accountId == accountId }
        val stored = StoredYouTubeAccount(
            accountId = accountId,
            displayName = session.displayName.ifBlank { existing?.displayName.orEmpty() },
            handleOrEmail = session.handleOrEmail.ifBlank { existing?.handleOrEmail.orEmpty() },
            avatarUrl = session.avatarUrl ?: existing?.avatarUrl,
            authUserIndex = validCreds.authUserIndex,
            pageId = validCreds.pageId.ifBlank { session.pageId },
            lastSyncedAtMs = if (session.lastSyncedAtMs > 0L) session.lastSyncedAtMs else (existing?.lastSyncedAtMs ?: 0L),
            isVerified = session.isVerified,
            needsReauth = session.needsReauth,
            cookieHeader = validCreds.cookieHeader,
            sapisid = validCreds.sapisid,
            visitorData = validCreds.visitorData,
            clientVersion = validCreds.clientVersion,
            dataSyncId = validCreds.dataSyncId,
            addedAtMs = existing?.addedAtMs?.takeIf { it > 0L } ?: nowMs,
            lastUsedAtMs = if (activate) nowMs else (existing?.lastUsedAtMs ?: nowMs)
        )
        val updatedList = current.accounts.filterNot { it.accountId == accountId } + stored
        val nextActiveId = if (activate || current.activeAccountId.isBlank()) accountId else current.activeAccountId
        val nextVault = sanitizeAndDeduplicate(updatedList, nextActiveId)
        return Result.success(nextVault to stored)
    }

    fun activateAccount(
        current: VaultState,
        accountId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<VaultState, StoredYouTubeAccount>? {
        val target = current.accounts.firstOrNull { it.accountId == accountId } ?: return null
        val refreshed = target.copy(lastUsedAtMs = nowMs)
        val updated = current.accounts.map { if (it.accountId == accountId) refreshed else it }
        return sanitizeAndDeduplicate(updated, accountId) to refreshed
    }

    fun removeAccount(current: VaultState, accountId: String): RemovalResult {
        val clean = sanitizeAndDeduplicate(current.accounts, current.activeAccountId)
        val wasActive = clean.activeAccountId == accountId
        val remaining = clean.accounts.filterNot { it.accountId == accountId }
        val nextActiveId = if (wasActive) {
            remaining.maxByOrNull { it.lastUsedAtMs }?.accountId.orEmpty()
        } else {
            clean.activeAccountId
        }
        val nextVault = sanitizeAndDeduplicate(remaining, nextActiveId)
        return RemovalResult(
            updatedVault = nextVault,
            removedWasActive = wasActive,
            nextActiveAccount = if (wasActive) nextVault.activeAccount else clean.activeAccount
        )
    }

    fun updateAccountHealth(
        current: VaultState,
        accountId: String,
        isVerified: Boolean,
        needsReauth: Boolean
    ): VaultState {
        val updated = current.accounts.map { acct ->
            if (acct.accountId == accountId) {
                acct.copy(isVerified = isVerified, needsReauth = needsReauth)
            } else {
                acct
            }
        }
        return sanitizeAndDeduplicate(updated, current.activeAccountId)
    }

    fun updateAccountSyncTimestamp(
        current: VaultState,
        accountId: String,
        timestampMs: Long
    ): VaultState {
        val updated = current.accounts.map { acct ->
            if (acct.accountId == accountId) {
                acct.copy(lastSyncedAtMs = timestampMs, isVerified = true, needsReauth = false)
            } else {
                acct
            }
        }
        return sanitizeAndDeduplicate(updated, current.activeAccountId)
    }

    fun encodeVault(accounts: List<StoredYouTubeAccount>): String =
        vaultJson.encodeToString(accounts)

    fun decodeVault(raw: String?): List<StoredYouTubeAccount> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            vaultJson.decodeFromString<List<StoredYouTubeAccount>>(raw)
        }.getOrDefault(emptyList())
    }
}
