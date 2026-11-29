package com.simpleaibrowser.sab.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Dashboard-only preferences (separate DataStore file from browser settings):
 * first-run wizard completion, dashboard lock (PIN hash + biometric flag + auto-lock delay).
 *
 * Browser settings deliberately live in [BrowserPreferences] ("sab_preferences") because the
 * browser observes that store live; dashboard-only state has no browser consumer.
 *
 * The PIN is stored ONLY as a PBKDF2 hash ("iterations:salt:key") from
 * [com.simpleaibrowser.sab.core.dashboard.PinHasher] — the raw PIN never touches storage.
 */
private val Context.sabDashboardDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sab_dashboard",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

data class DashboardPrefs(
    val setupCompleted: Boolean = false,
    val lockEnabled: Boolean = false,
    val pinHash: String = "",
    val biometricUnlockEnabled: Boolean = false,
    val autoLockMinutes: Int = 2
)

class DashboardPreferences(private val context: Context) {

    private object Keys {
        val SETUP_COMPLETED = booleanPreferencesKey("setup_completed")
        val LOCK_ENABLED = booleanPreferencesKey("dashboard_lock_enabled")
        val PIN_HASH = stringPreferencesKey("dashboard_pin_hash")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("dashboard_biometric_enabled")
        val AUTO_LOCK_MINUTES = intPreferencesKey("dashboard_auto_lock_minutes")
    }

    val prefsFlow: Flow<DashboardPrefs> = context.sabDashboardDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            DashboardPrefs(
                setupCompleted = prefs[Keys.SETUP_COMPLETED] ?: false,
                lockEnabled = prefs[Keys.LOCK_ENABLED] ?: false,
                pinHash = prefs[Keys.PIN_HASH].orEmpty(),
                biometricUnlockEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: false,
                autoLockMinutes = (prefs[Keys.AUTO_LOCK_MINUTES] ?: 2).coerceIn(1, 60)
            )
        }

    suspend fun setSetupCompleted() {
        context.sabDashboardDataStore.edit { it[Keys.SETUP_COMPLETED] = true }
    }

    /** Enables the lock; the PIN must already be verified against [pinHash] by the caller. */
    suspend fun setLock(pinHash: String, biometricEnabled: Boolean) {
        context.sabDashboardDataStore.edit { prefs ->
            prefs[Keys.LOCK_ENABLED] = true
            prefs[Keys.PIN_HASH] = pinHash
            prefs[Keys.BIOMETRIC_ENABLED] = biometricEnabled
        }
    }

    suspend fun clearLock() {
        context.sabDashboardDataStore.edit { prefs ->
            prefs[Keys.LOCK_ENABLED] = false
            prefs[Keys.PIN_HASH] = ""
            prefs[Keys.BIOMETRIC_ENABLED] = false
        }
    }

    suspend fun setBiometricUnlockEnabled(enabled: Boolean) {
        context.sabDashboardDataStore.edit { it[Keys.BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun setAutoLockMinutes(minutes: Int) {
        context.sabDashboardDataStore.edit { it[Keys.AUTO_LOCK_MINUTES] = minutes.coerceIn(1, 60) }
    }

    companion object {
        private val SETUP_KEY = booleanPreferencesKey("setup_completed")
        private val LOCK_KEY = booleanPreferencesKey("dashboard_lock_enabled")
        private val PIN_KEY = stringPreferencesKey("dashboard_pin_hash")
        private val BIOMETRIC_KEY = booleanPreferencesKey("dashboard_biometric_enabled")
        private val AUTO_LOCK_KEY = intPreferencesKey("dashboard_auto_lock_minutes")

        /**
         * Blocking read used by MainActivity.onCreate (decides the first-run redirect before
         * any UI is set) and by Robolectric tests that must pre-seed state before an activity
         * launches. DataStore has no synchronous API; the file is small and OS-cached.
         */
        fun isSetupCompletedBlocking(context: Context): Boolean = kotlinx.coroutines.runBlocking {
            context.sabDashboardDataStore.data.first()[SETUP_KEY] ?: false
        }

        fun blocking(context: Context): DashboardPrefs = kotlinx.coroutines.runBlocking {
            val prefs = context.sabDashboardDataStore.data.first()
            DashboardPrefs(
                setupCompleted = prefs[SETUP_KEY] ?: false,
                lockEnabled = prefs[LOCK_KEY] ?: false,
                pinHash = prefs[PIN_KEY].orEmpty(),
                biometricUnlockEnabled = prefs[BIOMETRIC_KEY] ?: false,
                autoLockMinutes = (prefs[AUTO_LOCK_KEY] ?: 2).coerceIn(1, 60)
            )
        }

        /** First-run/test seeding: marks setup complete without constructing the class. */
        suspend fun seedSetupCompleted(context: Context) {
            context.sabDashboardDataStore.edit { it[SETUP_KEY] = true }
        }
    }
}
