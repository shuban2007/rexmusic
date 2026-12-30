package com.rexmusic.app.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

private val Context.rexSecureTokenStore: DataStore<Preferences> by preferencesDataStore(
    name = "rexmusic_secure_tokens",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

data class StoredSpotifyCredentials(
    val accessToken: String = "",
    val refreshToken: String = "",
    val tokenIssuedAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
    val accountId: String = "",
    val displayName: String = "",
    val email: String = "",
    val productTier: String = "unknown",
    val avatarUrl: String = "",
    val reauthRequired: Boolean = false,
    val grantedScopes: String = ""
) {
    val hasActiveTokens: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank()
}

/**
 * Abstraction for encrypted credential persistence so unit/Robolectric tests can substitute
 * an in-memory implementation while Android devices use hardware-backed Android Keystore AES/GCM.
 */
interface TokenCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String?
}

class AndroidKeystoreAesGcmCipher(
    private val keyAlias: String = KEY_ALIAS
) : TokenCipher {

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = runCatching { ks.getKey(keyAlias, null) as? SecretKey }.getOrNull()
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + encrypted.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(encrypted, 0, packed, 1 + iv.size, encrypted.size)
        return PREFIX_V1 + Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    override fun decrypt(ciphertext: String): String? {
        if (ciphertext.isEmpty()) return ""
        if (!ciphertext.startsWith(PREFIX_V1)) return null
        return runCatching {
            val packed = Base64.decode(ciphertext.removePrefix(PREFIX_V1), Base64.NO_WRAP)
            if (packed.size < 14) return null
            val ivLen = packed[0].toInt() and 0xFF
            if (ivLen <= 0 || packed.size <= 1 + ivLen) return null
            val iv = packed.copyOfRange(1, 1 + ivLen)
            val encrypted = packed.copyOfRange(1 + ivLen, packed.size)
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "rexmusic_spotify_token_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PREFIX_V1 = "enc:v1:"
    }
}

/**
 * Modern replacement for deprecated `androidx.security:security-crypto` (`EncryptedSharedPreferences`):
 * combines asynchronous Preferences DataStore (zero main-thread blocking) with direct Android
 * Keystore AES-256-GCM encryption and corruption-safe recovery on OEM devices.
 *
 * Strictly stores ONLY Spotify tokens and Spotify account lifecycle metadata so YouTube Music
 * and local preferences remain 100% isolated.
 */
@Singleton
class SecureTokenStore(
    private val context: Context,
    private val cipher: TokenCipher
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context = context,
        cipher = AndroidKeystoreAesGcmCipher()
    )

    private val mutex = Mutex()

    private object Keys {
        val ACCESS_TOKEN = stringPreferencesKey("sp_enc_access_token")
        val REFRESH_TOKEN = stringPreferencesKey("sp_enc_refresh_token")
        val TOKEN_ISSUED_AT = longPreferencesKey("sp_token_issued_at_ms")
        val EXPIRES_AT = longPreferencesKey("sp_expires_at_ms")
        val ACCOUNT_ID = stringPreferencesKey("sp_account_id")
        val DISPLAY_NAME = stringPreferencesKey("sp_display_name")
        val EMAIL = stringPreferencesKey("sp_enc_email")
        val PRODUCT_TIER = stringPreferencesKey("sp_product_tier")
        val AVATAR_URL = stringPreferencesKey("sp_avatar_url")
        val REAUTH_REQUIRED = stringPreferencesKey("sp_reauth_required")
        val GRANTED_SCOPES = stringPreferencesKey("sp_granted_scopes")
        val PENDING_PKCE_VERIFIER = stringPreferencesKey("sp_enc_pkce_verifier")
        val PENDING_PKCE_STATE = stringPreferencesKey("sp_pkce_state")
        val PENDING_PKCE_CREATED_AT = longPreferencesKey("sp_pkce_created_at_ms")
        val PENDING_PKCE_CLIENT_ID = stringPreferencesKey("sp_pkce_client_id")
    }

    data class PendingPkceData(
        val codeVerifier: String,
        val state: String,
        val createdAtMs: Long,
        val clientId: String = ""
    )

    private suspend fun safeReadPrefs(): Preferences =
        context.rexSecureTokenStore.data
            .catch { err ->
                if (err is CancellationException) throw err
                emit(emptyPreferences())
            }
            .first()

    private fun Preferences.safeString(key: Preferences.Key<String>): String? =
        runCatching { this[key] }.getOrNull()

    private fun Preferences.safeLong(key: Preferences.Key<Long>): Long? =
        runCatching { this[key] }.getOrNull()

    suspend fun writePendingPkce(
        codeVerifier: String,
        state: String,
        createdAtMs: Long,
        clientId: String = ""
    ) = mutex.withLock {
        val encVerifier = safeEncrypt(codeVerifier) ?: return@withLock
        runCatching {
            context.rexSecureTokenStore.edit { prefs ->
                prefs[Keys.PENDING_PKCE_VERIFIER] = encVerifier
                prefs[Keys.PENDING_PKCE_STATE] = state
                prefs[Keys.PENDING_PKCE_CREATED_AT] = createdAtMs
                prefs[Keys.PENDING_PKCE_CLIENT_ID] = clientId.trim()
            }
        }
    }

    suspend fun readPendingPkce(): PendingPkceData? = mutex.withLock {
        val prefs = safeReadPrefs()
        val encVerifier = prefs.safeString(Keys.PENDING_PKCE_VERIFIER).orEmpty()
        val state = prefs.safeString(Keys.PENDING_PKCE_STATE).orEmpty()
        val createdAt = prefs.safeLong(Keys.PENDING_PKCE_CREATED_AT) ?: 0L
        val clientId = prefs.safeString(Keys.PENDING_PKCE_CLIENT_ID).orEmpty().trim()
        if (encVerifier.isBlank() || state.isBlank() || createdAt <= 0L) return null
        val verifier = runCatching { cipher.decrypt(encVerifier) }.getOrNull().orEmpty()
        if (verifier.isBlank()) return null
        PendingPkceData(codeVerifier = verifier, state = state, createdAtMs = createdAt, clientId = clientId)
    }

    suspend fun clearPendingPkce() = mutex.withLock {
        runCatching {
            context.rexSecureTokenStore.edit { prefs ->
                prefs.remove(Keys.PENDING_PKCE_VERIFIER)
                prefs.remove(Keys.PENDING_PKCE_STATE)
                prefs.remove(Keys.PENDING_PKCE_CREATED_AT)
                prefs.remove(Keys.PENDING_PKCE_CLIENT_ID)
            }
        }
    }

    suspend fun readSpotifyCredentials(): StoredSpotifyCredentials = mutex.withLock {
        val prefs = safeReadPrefs()
        val encAccess = prefs.safeString(Keys.ACCESS_TOKEN).orEmpty()
        val encRefresh = prefs.safeString(Keys.REFRESH_TOKEN).orEmpty()
        val encEmail = prefs.safeString(Keys.EMAIL).orEmpty()

        val access = if (encAccess.isBlank()) "" else runCatching { cipher.decrypt(encAccess) }.getOrNull() ?: ""
        val refresh = if (encRefresh.isBlank()) "" else runCatching { cipher.decrypt(encRefresh) }.getOrNull() ?: ""
        val email = if (encEmail.isBlank()) "" else runCatching { cipher.decrypt(encEmail) }.getOrNull() ?: ""

        // If encrypted tokens existed but Keystore key was invalidated (e.g., OEM backup restore or update),
        // treat cleanly as requiring re-login rather than crashing.
        val keyInvalidated = (encAccess.isNotBlank() && access.isEmpty()) ||
            (encRefresh.isNotBlank() && refresh.isEmpty())
        if (keyInvalidated) {
            clearSpotifyCredentialsUnlocked()
            return StoredSpotifyCredentials(reauthRequired = true)
        }

        StoredSpotifyCredentials(
            accessToken = access,
            refreshToken = refresh,
            tokenIssuedAtMs = prefs.safeLong(Keys.TOKEN_ISSUED_AT) ?: 0L,
            expiresAtMs = prefs.safeLong(Keys.EXPIRES_AT) ?: 0L,
            accountId = prefs.safeString(Keys.ACCOUNT_ID).orEmpty(),
            displayName = prefs.safeString(Keys.DISPLAY_NAME).orEmpty(),
            email = email,
            productTier = prefs.safeString(Keys.PRODUCT_TIER).orEmpty().ifBlank { "unknown" },
            avatarUrl = prefs.safeString(Keys.AVATAR_URL).orEmpty(),
            reauthRequired = prefs.safeString(Keys.REAUTH_REQUIRED) == "true",
            grantedScopes = prefs.safeString(Keys.GRANTED_SCOPES).orEmpty()
        )
    }

    suspend fun writeSpotifyCredentials(creds: StoredSpotifyCredentials) = mutex.withLock {
        val encAccess = if (creds.accessToken.isBlank()) "" else safeEncrypt(creds.accessToken)
        val encRefresh = if (creds.refreshToken.isBlank()) "" else safeEncrypt(creds.refreshToken)
        val encEmail = if (creds.email.isBlank()) "" else safeEncrypt(creds.email)
        val encryptFailed = (creds.accessToken.isNotBlank() && encAccess == null) ||
            (creds.refreshToken.isNotBlank() && encRefresh == null)

        runCatching {
            context.rexSecureTokenStore.edit { prefs ->
                prefs[Keys.ACCESS_TOKEN] = if (encryptFailed) "" else encAccess.orEmpty()
                prefs[Keys.REFRESH_TOKEN] = if (encryptFailed) "" else encRefresh.orEmpty()
                prefs[Keys.TOKEN_ISSUED_AT] = creds.tokenIssuedAtMs
                prefs[Keys.EXPIRES_AT] = creds.expiresAtMs
                prefs[Keys.ACCOUNT_ID] = creds.accountId
                prefs[Keys.DISPLAY_NAME] = creds.displayName
                prefs[Keys.EMAIL] = encEmail.orEmpty()
                prefs[Keys.PRODUCT_TIER] = creds.productTier.ifBlank { "unknown" }
                prefs[Keys.AVATAR_URL] = creds.avatarUrl
                prefs[Keys.REAUTH_REQUIRED] = (creds.reauthRequired || encryptFailed).toString()
                prefs[Keys.GRANTED_SCOPES] = creds.grantedScopes
            }
        }
    }

    suspend fun markSpotifyReauthRequired() = mutex.withLock {
        runCatching {
            context.rexSecureTokenStore.edit { prefs ->
                prefs.remove(Keys.ACCESS_TOKEN)
                prefs.remove(Keys.REFRESH_TOKEN)
                prefs.remove(Keys.TOKEN_ISSUED_AT)
                prefs.remove(Keys.EXPIRES_AT)
                prefs[Keys.REAUTH_REQUIRED] = "true"
            }
        }
    }

    suspend fun clearSpotifyCredentials() = mutex.withLock {
        clearSpotifyCredentialsUnlocked()
    }

    private suspend fun clearSpotifyCredentialsUnlocked() {
        runCatching {
            context.rexSecureTokenStore.edit { prefs ->
                prefs.clear()
            }
        }
    }

    private fun safeEncrypt(value: String): String? {
        return runCatching { cipher.encrypt(value) }
            .getOrElse {
                // Retry once after dropping potentially corrupted Keystore entry; never crash app launch
                runCatching {
                    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    ks.deleteEntry("rexmusic_spotify_token_aes_key_v1")
                }
                runCatching { cipher.encrypt(value) }.getOrNull()
            }
    }
}
