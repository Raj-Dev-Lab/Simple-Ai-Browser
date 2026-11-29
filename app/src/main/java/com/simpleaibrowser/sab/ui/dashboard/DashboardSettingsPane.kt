package com.simpleaibrowser.sab.ui.dashboard

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simpleaibrowser.sab.core.browser.BrowserMode
import com.simpleaibrowser.sab.core.browser.SecureRouting
import com.simpleaibrowser.sab.ui.screens.SecureRoutingUiState
import com.simpleaibrowser.sab.ui.screens.SettingsScreen
import com.simpleaibrowser.sab.ui.viewmodel.BrowserOverlay
import com.simpleaibrowser.sab.ui.viewmodel.BrowserViewModel
import com.simpleaibrowser.sab.ui.dashboard.DashboardViewModel
import kotlinx.coroutines.launch

/**
 * Dashboard SETTINGS section. Two layers:
 *
 * 1. Dashboard-only controls (browser mode + dashboard lock) that have no browser-side UI.
 * 2. The browser's own [SettingsScreen], embedded verbatim with its full callback wiring.
 *    This is a deliberate reuse decision: the browser and the dashboard share ONE settings
 *    implementation, writing the same DataStore keys, so a change made here is instantly
 *    visible in the browser (and re-applied to the live engine through the shared settings
 *    collector) — exactly the "edit in dashboard, browser updates instantly" requirement.
 *
 * The three callbacks that would open browser overlays (Extensions store, Download manager)
 * surface a toast instead: overlays live inside the browser window.
 */
@Composable
fun DashboardSettingsPane(
    browserViewModel: BrowserViewModel,
    dashboardViewModel: DashboardViewModel,
    onLaunchBrowser: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = androidx.compose.ui.platform.LocalContext.current
    val shareScope = rememberCoroutineScope()

    val settings by browserViewModel.settings.collectAsStateWithLifecycle()
    val rememberedSitePermissions by browserViewModel.rememberedSitePermissions.collectAsStateWithLifecycle()
    val diagnosticsSnapshot by browserViewModel.diagnostics.collectAsStateWithLifecycle()
    val installedExtensions by browserViewModel.extensions.installedExtensions.collectAsStateWithLifecycle()
    val incognitoShieldPhase by browserViewModel.incognitoShieldState.collectAsStateWithLifecycle()
    val activeRouting by browserViewModel.routingConfig.collectAsStateWithLifecycle()
    val routingRestartNeeded by browserViewModel.routingPendingRestart.collectAsStateWithLifecycle()
    val relayPhase by browserViewModel.relayState.collectAsStateWithLifecycle()
    val orbotInstalled = remember { browserViewModel.isOrbotAvailable() }

    val exportDataLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { browserViewModel.exportUserData(it) } }

    val importDataLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { browserViewModel.importUserData(it) } }

    val secureRoutingState = SecureRoutingUiState(
        shieldEnabled = settings.incognitoAutoShieldEnabled,
        shieldPhase = incognitoShieldPhase,
        routingMode = activeRouting.mode,
        socksHost = activeRouting.socksHost,
        socksPort = activeRouting.socksPort,
        pendingRestart = routingRestartNeeded,
        relayPhase = relayPhase,
        orbotInstalled = orbotInstalled
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // ---- Dashboard-only controls ----------------------------------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Dashboard & Settings", style = MaterialTheme.typography.titleLarge)
        }

        ModeAndLockCard(
            browserViewModel = browserViewModel,
            dashboardViewModel = dashboardViewModel
        )

        // ---- Embedded browser settings (full fidelity) -----------------------
        SettingsScreen(
            settings = settings,
            engineInfo = browserViewModel.engineInfo,
            installedExtensionsCount = installedExtensions.count { !it.isBuiltIn },
            onSelectSearchEngine = { browserViewModel.setSearchEngine(it) },
            onSelectThemePreset = { browserViewModel.setThemePreset(it) },
            onSelectAddressBarPosition = { browserViewModel.setAddressBarPosition(it) },
            onToggleRestoreTabs = { browserViewModel.setRestoreTabsOnStart(it) },
            onSelectDefaultTextZoom = { browserViewModel.setDefaultTextZoom(it) },
            onSelectTrackingLevel = { browserViewModel.setTrackingProtectionLevel(it) },
            onToggleDoNotTrack = { browserViewModel.setDoNotTrackEnabled(it) },
            onToggleGpc = { browserViewModel.setGlobalPrivacyControlEnabled(it) },
            onSelectCookieMode = { browserViewModel.setCookieIsolationMode(it) },
            onToggleCookiePurging = { browserViewModel.setCookiePurgingEnabled(it) },
            onToggleStripTrackingParams = { browserViewModel.setStripTrackingParams(it) },
            onToggleBounceTracking = { browserViewModel.setBounceTrackingProtection(it) },
            onToggleFingerprintingDefense = { browserViewModel.setFingerprintingDefense(it) },
            onToggleLocalNetworkProtection = { browserViewModel.setLocalNetworkProtection(it) },
            onToggleSafeBrowsing = { browserViewModel.setSafeBrowsingEnabled(it) },
            onUpdateDohConfig = { mode, customUrl, strict ->
                browserViewModel.setDnsOverHttpsConfig(mode, customUrl, strict)
            },
            onToggleClearOnExit = { browserViewModel.setClearPrivateDataOnExit(it) },
            onPurgeCookiesOnly = { browserViewModel.clearCookiesAndSiteDataOnly() },
            onToggleHttpsOnly = { browserViewModel.setHttpsOnlyEnabled(it) },
            onToggleForceDarkDefault = { browserViewModel.setForceDarkDefault(it) },
            onToggleWallpaper = { browserViewModel.setShowWallpaperOnStart(it) },
            onToggleAutoUpdateExtensions = { browserViewModel.setAutoUpdateExtensions(it) },
            onOpenExtensionsStore = {
                browserViewModel.showToast("Extensions live in the browser — open the browser to manage them")
            },
            onOpenDownloadManager = {
                browserViewModel.showToast("Downloads live in the browser — open the browser to manage them")
            },
            sitePermissions = rememberedSitePermissions,
            onRevokeSitePermission = { origin, permission ->
                browserViewModel.revokeSitePermission(origin, permission)
            },
            onResetAllSitePermissions = { browserViewModel.resetAllSitePermissions() },
            onExportData = { exportDataLauncher.launch("sab_backup_${System.currentTimeMillis()}.json") },
            onImportData = { importDataLauncher.launch(arrayOf("application/json", "text/*")) },
            secureRouting = secureRoutingState,
            onSetRoutingMode = { mode ->
                when (mode) {
                    SecureRouting.RoutingMode.OFF -> browserViewModel.setRoutingConfig(mode, "", 0)
                    SecureRouting.RoutingMode.TOR_ORBOT -> browserViewModel.setRoutingConfig(
                        mode,
                        SecureRouting.DEFAULT_TOR_HOST,
                        SecureRouting.DEFAULT_TOR_PORT
                    )
                    SecureRouting.RoutingMode.SOCKS5 -> browserViewModel.setRoutingConfig(
                        mode,
                        secureRoutingState.socksHost,
                        secureRoutingState.socksPort
                    )
                    SecureRouting.RoutingMode.PUBLIC_RELAY -> Unit
                }
            },
            onRouteCustomSocks = { host, port ->
                browserViewModel.setRoutingConfig(SecureRouting.RoutingMode.SOCKS5, host, port)
            },
            onTestRoute = { host, port -> browserViewModel.testSocksRoute(host, port) },
            onStartRelayScan = { browserViewModel.startRelayScan() },
            onConfirmRelay = { browserViewModel.confirmPublicRelay(it) },
            onDismissRelayResults = { browserViewModel.dismissRelayResults() },
            onStopRouting = { browserViewModel.setRoutingConfig(SecureRouting.RoutingMode.OFF, "", 0) },
            onRestartForRouting = { browserViewModel.restartToApplyRouting() },
            diagnostics = diagnosticsSnapshot,
            onLoadDiagnostics = { browserViewModel.loadDiagnostics() },
            onShareCrashReport = {
                shareScope.launch {
                    val report = browserViewModel.crashReportText()
                    if (report != null) {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "SAB crash report")
                            putExtra(Intent.EXTRA_TEXT, report)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(send, "Share SAB crash report"))
                        }
                    } else {
                        browserViewModel.showToast("No crash report available")
                    }
                }
            },
            onClearDiagnostics = { browserViewModel.clearDiagnostics() },
            onReEnableGeckoEngine = { browserViewModel.reEnableGeckoEngine() },
            onClearAllData = { browserViewModel.clearAllBrowsingData() },
            onDismiss = onBack
        )
    }
}

@Composable
private fun ModeAndLockCard(
    browserViewModel: BrowserViewModel,
    dashboardViewModel: DashboardViewModel
) {
    val settings by browserViewModel.settings.collectAsStateWithLifecycle()
    val prefs by dashboardViewModel.prefs.collectAsStateWithLifecycle()
    var showPinSetup by remember { mutableStateOf(false) }
    var showPinDisable by remember { mutableStateOf(false) }

    androidx.compose.material3.Card(
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "BROWSER MODE",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BrowserMode.entries.forEach { mode ->
                    androidx.compose.material3.FilterChip(
                        selected = settings.browserMode == mode,
                        onClick = { browserViewModel.setBrowserMode(mode) },
                        label = { Text(mode.displayName) }
                    )
                }
            }
            Text(
                settings.browserMode.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                "DASHBOARD LOCK",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (prefs.lockEnabled) "PIN lock is ON" else "Protect this dashboard with a PIN",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium
                )
                Switch(
                    checked = prefs.lockEnabled,
                    onCheckedChange = { enable ->
                        if (enable) showPinSetup = true else showPinDisable = true
                    }
                )
            }
            if (prefs.lockEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Fingerprint, contentDescription = null)
                    Text(
                        "Allow biometric unlock",
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Switch(
                        checked = prefs.biometricUnlockEnabled,
                        onCheckedChange = { dashboardViewModel.setBiometricUnlock(it) }
                    )
                }
            }
        }
    }

    if (showPinSetup) {
        PinSetupDialog(
            title = "Set dashboard PIN",
            onDismiss = { showPinSetup = false },
            onConfirm = { pin, biometric ->
                dashboardViewModel.setNewPin(pin, biometric)
                showPinSetup = false
            }
        )
    }
    if (showPinDisable) {
        PinDisableDialog(
            dashboardViewModel = dashboardViewModel,
            onDismiss = { showPinDisable = false }
        )
    }
}

@Composable
private fun PinSetupDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: (pin: CharArray, biometric: Boolean) -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var biometric by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter { c -> c.isDigit() }.take(16) },
                    label = { Text("PIN (4-16 digits)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it.filter { c -> c.isDigit() }.take(16) },
                    label = { Text("Repeat PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Fingerprint, contentDescription = null)
                    Text(
                        "Also allow biometric unlock",
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    Switch(checked = biometric, onCheckedChange = { biometric = it })
                }
                if (error != null) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (pin.length < 4 || pin != confirm) {
                    error = "PINs must match and be 4+ digits"
                } else {
                    onConfirm(pin.toCharArray(), biometric)
                    pin = ""
                    confirm = ""
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PinDisableDialog(
    dashboardViewModel: DashboardViewModel,
    onDismiss: () -> Unit
) {
    // Removing the lock requires re-auth with the CURRENT PIN: verifyCurrentPin runs the
    // PBKDF2 check off the main thread and only invokes onVerified on success.
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove dashboard lock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter { c -> c.isDigit() }.take(16) },
                    label = { Text("Current PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                if (error != null) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                dashboardViewModel.verifyCurrentPin(pin.toCharArray()) {
                    dashboardViewModel.disableLock()
                    onDismiss()
                }
            }) { Text("Verify & remove") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
