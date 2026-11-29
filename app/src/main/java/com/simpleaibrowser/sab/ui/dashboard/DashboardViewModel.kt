package com.simpleaibrowser.sab.ui.dashboard

import android.app.Application
import android.content.Context
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.simpleaibrowser.sab.core.browser.BrowserMode
import com.simpleaibrowser.sab.core.dashboard.PinHasher
import com.simpleaibrowser.sab.core.dashboard.Totp
import com.simpleaibrowser.sab.core.dashboard.VaultCipher
import com.simpleaibrowser.sab.core.dashboard.AndroidKeyStoreVaultCipher
import com.simpleaibrowser.sab.data.DashboardPreferences
import com.simpleaibrowser.sab.data.DashboardPrefs
import com.simpleaibrowser.sab.data.SabDatabase
import com.simpleaibrowser.sab.data.TotpEntryEntity
import com.simpleaibrowser.sab.data.VaultEntryEntity
import com.simpleaibrowser.sab.data.VaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SAB Dashboard ViewModel: first-run setup, dashboard lock (PIN + biometric gate), password
 * vault and TOTP authenticator.
 *
 * CONSTRUCTION-ORDER RULE (this exact class of bug killed releases 1.6.0–1.6.2): every state
 * field below is declared BEFORE any `init` collector that touches it. viewModelScope runs on
 * Dispatchers.Main.immediate — on a real device the init collectors execute synchronously
 * during construction, so a collector writing to a field declared later would crash with an
 * NPE (see BrowserViewModelConstructionTest).
 */
class DashboardViewModel(application: Application) : AndroidViewModel(application) {

    // ----------------------------------------------------------------- state (all before init)

    private val appContext: Context = application.applicationContext

    /**
     * Lazy on purpose: the AndroidKeyStore is not available in unit-test VMs, and touching it
     * inside the constructor would make the whole DashboardViewModel un-creatable under
     * Robolectric. First vault access happens after unlock, when the cipher is really needed.
     */
    private val vaultCipher: VaultCipher by lazy { AndroidKeyStoreVaultCipher.getInstance() }
    val vault: VaultRepository by lazy { VaultRepository(SabDatabase.getInstance(appContext), vaultCipher) }
    private val dashPrefs = DashboardPreferences(appContext)

    private val _prefs = MutableStateFlow(DashboardPrefs())
    val prefs: StateFlow<DashboardPrefs> = _prefs.asStateFlow()

    /** True once the dashboard DataStore has delivered its first snapshot (gates the UI). */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** Lock gate: true = content hidden behind PIN/biometric. */
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private val _failedPinAttempts = MutableStateFlow(0)
    val failedPinAttempts: StateFlow<Int> = _failedPinAttempts.asStateFlow()

    /** Epoch millis until which PIN entry is refused (after 5 wrong attempts: 30s cooldown). */
    private val _pinLockoutUntil = MutableStateFlow(0L)
    val pinLockoutUntil: StateFlow<Long> = _pinLockoutUntil.asStateFlow()

    private val _passwordRows = MutableStateFlow<List<VaultEntryEntity>>(emptyList())
    val passwordRows: StateFlow<List<VaultEntryEntity>> = _passwordRows.asStateFlow()

    private val _totpRows = MutableStateFlow<List<TotpEntryEntity>>(emptyList())
    val totpRows: StateFlow<List<TotpEntryEntity>> = _totpRows.asStateFlow()

    /** Decrypted passwords shown on screen; wiped on lock. Map<rowId, plain>. */
    private val _revealedPasswords = MutableStateFlow<Map<Long, String>>(emptyMap())
    val revealedPasswords: StateFlow<Map<Long, String>> = _revealedPasswords.asStateFlow()

    /** Decrypted TOTP configs while unlocked; wiped on lock. */
    private val _totpConfigs = MutableStateFlow<Map<Long, Totp.OtpAuthConfig>>(emptyMap())
    val totpConfigs: StateFlow<Map<Long, Totp.OtpAuthConfig>> = _totpConfigs.asStateFlow()

    data class TotpCode(val code: String, val secondsRemaining: Int)

    /** Live codes recomputed every second while unlocked. */
    private val _totpCodes = MutableStateFlow<Map<Long, TotpCode>>(emptyMap())
    val totpCodes: StateFlow<Map<Long, TotpCode>> = _totpCodes.asStateFlow()

    /** One-shot user feedback line (mirrors BrowserViewModel.toastMessage). */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _backgroundedAtMs = MutableStateFlow(0L)

    // --------------------------------------------------------------------------- init block

    init {
        viewModelScope.launch(Dispatchers.Main) {
            runCatching {
                dashPrefs.prefsFlow.collect { snapshot ->
                    _prefs.value = snapshot
                    _ready.value = true
                    if (!snapshot.lockEnabled) _locked.value = false
                }
            }.onFailure { android.util.Log.e("SabDashboard", "prefs collector failed", it) }
        }
        viewModelScope.launch(Dispatchers.Main) {
            runCatching {
                vault.passwordRows.collect { _passwordRows.value = it }
            }.onFailure { android.util.Log.e("SabDashboard", "vault collector failed", it) }
        }
        viewModelScope.launch(Dispatchers.Main) {
            runCatching {
                vault.totpRows.collect { _totpRows.value = it }
            }.onFailure { android.util.Log.e("SabDashboard", "totp collector failed", it) }
        }
        // 1 Hz code ticker. Codes only exist while the dashboard is unlocked; the secrets map
        // is empty when locked so the compute is trivial and wipes are respected.
        viewModelScope.launch(Dispatchers.Main) {
            while (isActive) {
                val configs = _totpConfigs.value
                if (configs.isEmpty() || _locked.value) {
                    if (_totpCodes.value.isNotEmpty()) _totpCodes.value = emptyMap()
                } else {
                    val nowSec = System.currentTimeMillis() / 1000
                    _totpCodes.value = configs.mapValues { (_, cfg) ->
                        TotpCode(
                            code = Totp.generate(
                                secret = cfg.secret,
                                unixSeconds = nowSec,
                                periodSeconds = cfg.periodSeconds,
                                digits = cfg.digits,
                                algorithm = cfg.algorithm
                            ),
                            secondsRemaining = Totp.secondsRemaining(nowSec, cfg.periodSeconds)
                        )
                    }
                }
                delay(1_000)
            }
        }
    }

    // ---------------------------------------------------------------------- lock management

    fun unlockWithPin(pin: CharArray): Boolean {
        val stored = _prefs.value.pinHash
        if (stored.isBlank()) return false
        val now = System.currentTimeMillis()
        if (_pinLockoutUntil.value > now) return false
        val ok = PinHasher.verify(pin, stored)
        if (ok) {
            _locked.value = false
            _failedPinAttempts.value = 0
            onUnlocked()
        } else {
            val attempts = _failedPinAttempts.value + 1
            _failedPinAttempts.value = attempts
            if (attempts >= MAX_PIN_ATTEMPTS) {
                _pinLockoutUntil.value = now + PIN_LOCKOUT_MS
                _failedPinAttempts.value = 0
                _message.value = "Too many attempts — locked for ${PIN_LOCKOUT_MS / 1000}s"
            }
        }
        return ok
    }

    /** Called by the activity after a successful BiometricPrompt. */
    fun unlockWithBiometric() {
        _locked.value = false
        _failedPinAttempts.value = 0
        onUnlocked()
    }

    fun lockNow() {
        _locked.value = true
        wipeSecrets()
    }

    fun notifyBackgrounded() {
        _backgroundedAtMs.value = System.currentTimeMillis()
    }

    /** Re-locks when the dashboard spent longer in the background than the auto-lock delay. */
    fun evaluateAutoLockOnResume() {
        val away = _backgroundedAtMs.value
        _backgroundedAtMs.value = 0L
        if (away == 0L || _locked.value || !_prefs.value.lockEnabled) return
        val awaySeconds = (System.currentTimeMillis() - away) / 1000
        if (awaySeconds >= _prefs.value.autoLockMinutes * 60L) {
            _locked.value = true
            wipeSecrets()
        }
    }

    /** PIN setup from the wizard or settings. Verifies length/digits via PinHasher.hash. */
    fun setNewPin(pin: CharArray, biometricEnabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val hashed = PinHasher.hash(pin)
            if (hashed == null) {
                _message.value = "PIN must be ${PinHasher.MIN_PIN_LENGTH}-${PinHasher.MAX_PIN_LENGTH} digits"
                return@launch
            }
            dashPrefs.setLock(hashed, biometricEnabled)
            _locked.value = false
            _message.value = "Dashboard lock enabled"
        }
    }

    /** Requires re-auth with the CURRENT pin before the lock can be removed or changed. */
    fun verifyCurrentPin(pin: CharArray, onVerified: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            if (PinHasher.verify(pin, _prefs.value.pinHash)) {
                withContext(Dispatchers.Main) { onVerified() }
            } else {
                withContext(Dispatchers.Main) { _message.value = "Wrong PIN" }
            }
        }
    }

    fun disableLock() {
        viewModelScope.launch(Dispatchers.IO) {
            dashPrefs.clearLock()
            wipeSecrets()
        }
    }

    fun setBiometricUnlock(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { dashPrefs.setBiometricUnlockEnabled(enabled) }
    }

    // ------------------------------------------------------------------------- first-run flow

    fun completeSetup() {
        viewModelScope.launch(Dispatchers.IO) { dashPrefs.setSetupCompleted() }
    }

    // --------------------------------------------------------------------------- vault: passwords

    fun addPassword(title: String, username: String, password: String, url: String, notes: String) {
        if (guardLocked()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { vault.addPassword(title, username, password, url, notes) }
                .onFailure { _message.value = "Could not save: ${it.message}" }
        }
    }

    fun updatePassword(id: Long, title: String, username: String, password: String?, url: String, notes: String) {
        if (guardLocked()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { vault.updatePassword(id, title, username, password, url, notes) }
                .onFailure { _message.value = "Could not update: ${it.message}" }
        }
    }

    fun deletePassword(id: Long) {
        if (guardLocked()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { vault.deletePassword(id) }
            _revealedPasswords.value = _revealedPasswords.value - id
        }
    }

    fun revealPassword(id: Long) {
        if (guardLocked()) return
        viewModelScope.launch(Dispatchers.IO) {
            val plain = runCatching { vault.revealPassword(id) }.getOrNull()
            if (plain == null) {
                _message.value = "Could not decrypt (key unavailable?)"
            } else {
                _revealedPasswords.value = _revealedPasswords.value + (id to plain)
            }
        }
    }

    fun hidePassword(id: Long) {
        _revealedPasswords.value = _revealedPasswords.value - id
    }

    fun clearRevealedPasswords() {
        _revealedPasswords.value = emptyMap()
    }

    // --------------------------------------------------------------------------- vault: TOTP

    /**
     * Accepts either a full otpauth://totp/... URI or a bare Base32 secret. Returns an error
     * string on invalid input, null on success.
     */
    fun addTotp(label: String, issuer: String, uriOrSecret: String): String? {
        if (guardLocked()) return "Unlock the dashboard first"
        val trimmed = uriOrSecret.trim()
        val config = if (trimmed.startsWith("otpauth://", ignoreCase = true)) {
            Totp.parseOtpAuthUri(trimmed)
        } else {
            val secret = runCatching { Totp.base32Decode(trimmed) }.getOrNull()
            when {
                secret == null || secret.isEmpty() ->
                    return "Secret must be an otpauth:// URI or Base32 (A-Z, 2-7)"
                else -> Totp.OtpAuthConfig(
                    label = label.ifBlank { "Token" },
                    issuer = issuer,
                    secret = secret,
                    algorithm = Totp.Algorithm.SHA1,
                    digits = Totp.DEFAULT_DIGITS,
                    periodSeconds = Totp.DEFAULT_PERIOD_SECONDS
                )
            }
        } ?: return "Invalid otpauth:// URI (missing secret?)"

        viewModelScope.launch(Dispatchers.IO) {
            runCatching { vault.addTotp(label, issuer, config) }
                .onFailure { _message.value = "Could not save: ${it.message}" }
        }
        return null
    }

    fun deleteTotp(id: Long) {
        if (guardLocked()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { vault.deleteTotp(id) }
        }
    }

    /** Base64 of the decrypted secret (for "show secret" in the edit sheet). */
    fun revealTotpSecretB64(id: Long, onResult: (String?) -> Unit) {
        if (guardLocked()) {
            onResult(null)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val cfg = runCatching { vault.revealTotpSecret(id) }.getOrNull()
            val b64 = cfg?.let {
                Base64.encodeToString(it.secret, Base64.NO_WRAP or Base64.NO_PADDING)
            }
            withContext(Dispatchers.Main) { onResult(b64) }
        }
    }

    // ------------------------------------------------------------------------------ internals

    private fun onUnlocked() {
        // Decrypt TOTP seeds once per unlock; passwords decrypt on demand (reveal tap).
        viewModelScope.launch(Dispatchers.IO) {
            val rows = _totpRows.value
            val configs = rows.mapNotNull { row ->
                runCatching { row.id to vault.revealTotpSecret(row.id)!! }.getOrNull()
            }.toMap()
            _totpConfigs.value = configs
        }
    }

    private fun wipeSecrets() {
        _revealedPasswords.value = emptyMap()
        _totpConfigs.value = emptyMap()
        _totpCodes.value = emptyMap()
    }

    private fun guardLocked(): Boolean {
        if (_locked.value) {
            _message.value = "Dashboard is locked"
            return true
        }
        return false
    }

    fun clearMessage() {
        _message.value = null
    }

    companion object {
        private const val MAX_PIN_ATTEMPTS = 5
        private const val PIN_LOCKOUT_MS = 30_000L
    }
}
