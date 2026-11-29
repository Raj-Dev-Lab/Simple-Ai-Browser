package com.example

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import com.simpleaibrowser.sab.core.browser.BrowserMode
import com.simpleaibrowser.sab.data.DashboardPreferences
import com.simpleaibrowser.sab.ui.dashboard.DashboardRoot
import com.simpleaibrowser.sab.ui.dashboard.DashboardViewModel
import com.simpleaibrowser.sab.ui.theme.SabBrowserTheme
import com.simpleaibrowser.sab.ui.viewmodel.BrowserViewModel

/**
 * SAB Dashboard (replaces the old SabRecoveryActivity in the second launcher slot).
 *
 * Two entry modes:
 *  - First run (fresh install, launcher tap): shows the setup wizard (theme, mode, tweaks,
 *    optional PIN) and "Save and Launch" opens the browser. MainActivity redirects here
 *    while setup is incomplete.
 *  - Normal run: the settings/vault/authenticator hub. Lockable (PIN + biometric); settings
 *    written here propagate live into a running browser via the shared DataStore (both
 *    activities share this process, the engine and BrowserPreferences).
 *
 * Extends AppCompatActivity because BiometricPrompt requires a FragmentActivity.
 */
class DashboardActivity : FragmentActivity() {

    private val browserViewModel: BrowserViewModel by viewModels()
    private val dashboardViewModel: DashboardViewModel by viewModels()

    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingClipboardClear: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val firstRun = intent.getBooleanExtra(EXTRA_FIRST_RUN, false) &&
            !DashboardPreferences.isSetupCompletedBlocking(this)

        setContent {
            val settings by browserViewModel.settings.collectAsStateWithLifecycle()
            SabBrowserTheme(preset = settings.themePreset) {
                DashboardRoot(
                    browserViewModel = browserViewModel,
                    dashboardViewModel = dashboardViewModel,
                    isSetupMode = firstRun,
                    onLaunchBrowser = { launchBrowser() },
                    onBiometricUnlock = { showBiometricPrompt() },
                    onCopySensitive = { label, text -> copySensitive(label, text) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        dashboardViewModel.evaluateAutoLockOnResume()
    }

    override fun onPause() {
        super.onPause()
        dashboardViewModel.notifyBackgrounded()
    }

    /** Launches the browser in the given mode (Lite / Full switch happens live via DataStore). */
    private fun launchBrowser(mode: BrowserMode? = null) {
        if (mode != null) {
            browserViewModel.setBrowserMode(mode)
        }
        // Let the mode write land before the browser reads it (same process, sequential enough
        // via the main-thread launch order; the extra beat avoids a one-frame flicker).
        mainHandler.postDelayed({
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            })
        }, 120)
        finish()
    }

    private fun showBiometricPrompt() {
        val manager = BiometricManager.from(this)
        val canAuth = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this, "Biometrics not enrolled", Toast.LENGTH_SHORT).show()
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    dashboardViewModel.unlockWithBiometric()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        Toast.makeText(this@DashboardActivity, errString, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock SAB Dashboard")
            .setSubtitle("Biometric unlock for your vault and authenticator")
            .setNegativeButtonText("Use PIN")
            .build()
        prompt.authenticate(info)
    }

    /**
     * Copies a secret to the clipboard and clears it again after CLIPBOARD_CLEAR_SECONDS so
     * secrets don't linger in the clipboard history forever (same model as password managers).
     * Only our own clip is cleared — the user's other clipboard content is never touched.
     */
    private fun copySensitive(label: String, text: String) {
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        pendingClipboardClear?.let { mainHandler.removeCallbacks(it) }
        val clear = Runnable {
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0 && clip.getItemAt(0).text?.toString() == text) {
                clipboard.clearPrimaryClip()
            }
            pendingClipboardClear = null
        }
        pendingClipboardClear = clear
        mainHandler.postDelayed(clear, CLIPBOARD_CLEAR_SECONDS * 1000L)
    }

    companion object {
        /** Set by MainActivity when it redirects a launcher tap during first-run setup. */
        const val EXTRA_FIRST_RUN = "com.simpleaibrowser.sab.EXTRA_FIRST_RUN"

        private const val CLIPBOARD_CLEAR_SECONDS = 60L
    }
}
