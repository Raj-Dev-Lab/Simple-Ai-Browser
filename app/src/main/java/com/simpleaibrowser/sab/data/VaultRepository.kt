package com.simpleaibrowser.sab.data

import com.simpleaibrowser.sab.core.dashboard.Totp
import com.simpleaibrowser.sab.core.dashboard.VaultCipher
import com.simpleaibrowser.sab.core.dashboard.decryptString
import com.simpleaibrowser.sab.core.dashboard.encryptString
import kotlinx.coroutines.flow.Flow

/**
 * Dashboard vault: passwords and TOTP seeds, encrypted at rest with the injected
 * [VaultCipher] (AndroidKeyStore in production, a local-key cipher in Robolectric tests).
 *
 * Invariants:
 *  - Plaintext secrets are NEVER returned in Flow emissions — rows carry ciphertext only.
 *  - Reveal APIs decrypt on demand; callers (DashboardViewModel) hold plaintext in memory
 *    only while the dashboard is unlocked and clear it on lock.
 *  - Updating a password with a null password keeps the existing ciphertext (edit title
 *    without re-entering the secret).
 */
class VaultRepository(
    database: SabDatabase,
    private val cipher: VaultCipher
) {
    private val vaultDao = database.vaultDao()
    private val totpDao = database.totpDao()

    /** Ciphertext rows — the UI renders titles/usernames only, never raw payloads. */
    val passwordRows: Flow<List<VaultEntryEntity>> = vaultDao.getAll()
    val totpRows: Flow<List<TotpEntryEntity>> = totpDao.getAll()

    suspend fun addPassword(
        title: String,
        username: String,
        password: String,
        url: String,
        notes: String
    ): Long = vaultDao.upsert(
        VaultEntryEntity(
            title = title.trim(),
            username = username.trim(),
            url = url.trim(),
            passwordCipher = cipher.encryptString(password),
            notesCipher = notes.takeIf { it.isNotBlank() }?.let { cipher.encryptString(it) },
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
    )

    /** password == null keeps the stored secret unchanged. */
    suspend fun updatePassword(
        id: Long,
        title: String,
        username: String,
        password: String?,
        url: String,
        notes: String
    ) {
        val existing = vaultDao.getById(id) ?: return
        vaultDao.upsert(
            existing.copy(
                title = title.trim(),
                username = username.trim(),
                url = url.trim(),
                passwordCipher = password?.let { cipher.encryptString(it) } ?: existing.passwordCipher,
                notesCipher = notes.takeIf { it.isNotBlank() }?.let { cipher.encryptString(it) },
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deletePassword(id: Long) = vaultDao.delete(id)

    suspend fun clearAllPasswords() = vaultDao.clearAll()

    /** Decrypts the stored password; null when the row is gone or the payload fails to open. */
    suspend fun revealPassword(id: Long): String? = runCatching {
        val row = vaultDao.getById(id) ?: return null
        cipher.decryptString(row.passwordCipher)
    }.getOrNull()

    suspend fun revealNotes(id: Long): String? = runCatching {
        val row = vaultDao.getById(id) ?: return null
        row.notesCipher?.let { cipher.decryptString(it) }
    }.getOrNull()

    suspend fun addTotp(
        label: String,
        issuer: String,
        config: Totp.OtpAuthConfig
    ): Long = totpDao.upsert(
        TotpEntryEntity(
            label = label.trim().ifBlank { config.label },
            issuer = issuer.trim().ifBlank { config.issuer },
            secretCipher = cipher.encrypt(config.secret),
            algorithm = config.algorithm.id,
            digits = config.digits,
            period = config.periodSeconds,
            createdAt = System.currentTimeMillis()
        )
    )

    suspend fun deleteTotp(id: Long) = totpDao.delete(id)

    suspend fun clearAllTotp() = totpDao.clearAll()

    /** Decrypts the stored seed back into a full config; null when gone or undecryptable. */
    suspend fun revealTotpSecret(id: Long): Totp.OtpAuthConfig? = runCatching {
        val row = totpDao.getById(id) ?: return null
        Totp.OtpAuthConfig(
            label = row.label,
            issuer = row.issuer,
            secret = cipher.decrypt(row.secretCipher),
            algorithm = Totp.Algorithm.fromId(row.algorithm),
            digits = row.digits,
            periodSeconds = row.period
        )
    }.getOrNull()
}
