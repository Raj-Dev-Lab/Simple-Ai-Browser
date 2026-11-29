package com.simpleaibrowser.sab.ui.dashboard

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simpleaibrowser.sab.core.browser.BrowserMode
import com.simpleaibrowser.sab.core.browser.ThemePreset
import com.simpleaibrowser.sab.core.dashboard.PasswordStrength
import com.simpleaibrowser.sab.core.dashboard.PinHasher
import com.simpleaibrowser.sab.data.TotpEntryEntity
import com.simpleaibrowser.sab.data.VaultEntryEntity
import com.simpleaibrowser.sab.ui.viewmodel.BrowserViewModel
import java.security.SecureRandom
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * SAB Dashboard root. Screen selection + the three gates:
 * 1. DataStore readiness (first prefs snapshot)
 * 2. First-run wizard (fresh install, launcher tap redirected by MainActivity)
 * 3. Dashboard lock (PIN keypad / biometric)
 */
@Composable
fun DashboardRoot(
    browserViewModel: BrowserViewModel,
    dashboardViewModel: DashboardViewModel,
    isSetupMode: Boolean,
    onLaunchBrowser: () -> Unit,
    onBiometricUnlock: () -> Unit,
    onCopySensitive: (String, String) -> Unit
) {
    val prefs by dashboardViewModel.prefs.collectAsStateWithLifecycle()
    val ready by dashboardViewModel.ready.collectAsStateWithLifecycle()
    val locked by dashboardViewModel.locked.collectAsStateWithLifecycle()
    val message by dashboardViewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // One-shot feedback from the VM as a toast (same model as the browser's toastMessage).
    LaunchedEffect(message) {
        message?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            dashboardViewModel.clearMessage()
        }
    }

    var section by rememberSaveable { mutableStateOf(DashboardSection.HOME.name) }

    when {
        !ready -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
        }

        isSetupMode && !prefs.setupCompleted -> {
            SetupWizard(
                browserViewModel = browserViewModel,
                dashboardViewModel = dashboardViewModel,
                onLaunchBrowser = onLaunchBrowser
            )
        }

        prefs.lockEnabled && locked -> {
            LockScreen(
                dashboardViewModel = dashboardViewModel,
                onBiometricUnlock = onBiometricUnlock
            )
        }

        else -> {
            when (DashboardSection.valueOf(section)) {
                DashboardSection.HOME -> DashboardHome(
                    browserViewModel = browserViewModel,
                    dashboardViewModel = dashboardViewModel,
                    onLaunchBrowser = onLaunchBrowser,
                    onOpenSection = { section = it.name }
                )
                DashboardSection.PASSWORDS -> PasswordsScreen(
                    dashboardViewModel = dashboardViewModel,
                    onCopySensitive = onCopySensitive,
                    onBack = { section = DashboardSection.HOME.name }
                )
                DashboardSection.AUTHENTICATOR -> AuthenticatorScreen(
                    dashboardViewModel = dashboardViewModel,
                    onCopySensitive = onCopySensitive,
                    onBack = { section = DashboardSection.HOME.name }
                )
                DashboardSection.SETTINGS -> DashboardSettingsPane(
                    browserViewModel = browserViewModel,
                    dashboardViewModel = dashboardViewModel,
                    onLaunchBrowser = onLaunchBrowser,
                    onBack = { section = DashboardSection.HOME.name }
                )
                DashboardSection.DIAGNOSTICS -> DashboardDiagnosticsPane(
                    browserViewModel = browserViewModel,
                    onLaunchBrowser = onLaunchBrowser,
                    onBack = { section = DashboardSection.HOME.name }
                )
            }
        }
    }
}

enum class DashboardSection { HOME, PASSWORDS, AUTHENTICATOR, SETTINGS, DIAGNOSTICS }

// -------------------------------------------------------------------------------- LockScreen

@Composable
fun LockScreen(
    dashboardViewModel: DashboardViewModel,
    onBiometricUnlock: () -> Unit
) {
    val prefs by dashboardViewModel.prefs.collectAsStateWithLifecycle()
    val lockoutUntil by dashboardViewModel.pinLockoutUntil.collectAsStateWithLifecycle()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Ticker for the lockout countdown.
    LaunchedEffect(lockoutUntil) {
        while (lockoutUntil > System.currentTimeMillis()) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(500)
        }
        nowMs = System.currentTimeMillis()
    }

    val secondsLeft = ((lockoutUntil - nowMs) / 1000).coerceAtLeast(0)

    fun submit() {
        if (secondsLeft > 0) return
        val ok = dashboardViewModel.unlockWithPin(pin.toCharArray())
        if (ok) {
            pin = ""
        } else {
            error = "Wrong PIN"
            pin = ""
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text("SAB Dashboard locked", style = MaterialTheme.typography.titleLarge)
            Text(
                "Enter your PIN to unlock the vault and settings",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = "•".repeat(pin.length).ifEmpty { "—" },
                fontSize = 28.sp,
                letterSpacing = 8.sp,
                fontFamily = FontFamily.Monospace
            )
            if (error != null) {
                Spacer(Modifier.height(6.dp))
                Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (secondsLeft > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Cooldown: ${secondsLeft}s",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(Modifier.height(18.dp))
            PinPad(
                enabled = secondsLeft <= 0,
                onDigit = { d -> if (pin.length < PinHasher.MAX_PIN_LENGTH) { pin += d; error = null } },
                onBackspace = { pin = pin.dropLast(1) },
                onSubmit = { submit() },
                onBiometric = if (prefs.biometricUnlockEnabled) {
                    { onBiometricUnlock() }
                } else null
            )
        }
    }
}

@Composable
private fun PinPad(
    enabled: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onBiometric: (() -> Unit)?
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        listOf(
            listOf('1', '2', '3'),
            listOf('4', '5', '6'),
            listOf('7', '8', '9')
        ).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { d ->
                    KeyCap(label = d.toString(), enabled = enabled, onClick = { onDigit(d) })
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBiometric != null) {
                KeyCapIcon(icon = Icons.Filled.Fingerprint, enabled = enabled, onClick = onBiometric)
            } else {
                Spacer(Modifier.width(56.dp))
            }
            KeyCap(label = "0", enabled = enabled, onClick = { onDigit('0') })
            KeyCap(label = "⌫", enabled = enabled, onClick = onBackspace)
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = onSubmit, enabled = enabled) { Text("Unlock") }
    }
}

@Composable
private fun KeyCap(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 68.dp, height = 56.dp)
            .background(
                MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(14.dp)
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun KeyCapIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 68.dp, height = 56.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(26.dp))
    }
}

// ------------------------------------------------------------------------------- SetupWizard

private val wizardSwatches: Map<ThemePreset, Pair<Color, Color>> = mapOf(
    ThemePreset.OBSIDIAN_CRIMSON to Pair(Color(0xFF0B0D14), Color(0xFFFF2E54)),
    ThemePreset.MIDNIGHT_CYAN to Pair(Color(0xFF0F1626), Color(0xFF00D4FF)),
    ThemePreset.AURORA_VELVET to Pair(Color(0xFF17101F), Color(0xFFB36BFF)),
    ThemePreset.DAYLIGHT_CLEAN to Pair(Color(0xFFF7F5F2), Color(0xFFC8102E))
)

@Composable
fun SetupWizard(
    browserViewModel: BrowserViewModel,
    dashboardViewModel: DashboardViewModel,
    onLaunchBrowser: () -> Unit
) {
    val settings by browserViewModel.settings.collectAsStateWithLifecycle()
    var pin by remember { mutableStateOf("") }
    var pinConfirm by remember { mutableStateOf("") }
    var wantLock by remember { mutableStateOf(false) }
    var wantBiometric by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "welcome") {
            Column {
                Text("Welcome to SAB", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Set up your browser once — the browser itself stays clean. You can change everything later in this dashboard.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "theme") {
            DashboardCard(title = "PICK YOUR THEME") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ThemePreset.entries.forEach { preset ->
                        val (bg, accent) = wizardSwatches[preset]!!
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .background(bg, CircleShape)
                                    .clickable { browserViewModel.setThemePreset(preset) },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .background(accent, CircleShape)
                                )
                            }
                            Text(
                                preset.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (settings.themePreset == preset) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item(key = "mode") {
            DashboardCard(title = "CHOOSE A MODE") {
                listOf(BrowserMode.LITE, BrowserMode.FULL).forEach { mode ->
                    val selected = settings.browserMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { browserViewModel.setBrowserMode(mode) }
                            .padding(12.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(mode.displayName, fontWeight = FontWeight.SemiBold)
                            Text(
                                mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Checkbox(checked = selected, onCheckedChange = { browserViewModel.setBrowserMode(mode) })
                    }
                }
            }
        }

        item(key = "tweaks") {
            DashboardCard(title = "QUICK TWEAKS") {
                Text("Address bar", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.simpleaibrowser.sab.core.browser.AddressBarPosition.entries.forEach { pos ->
                        FilterChip(
                            selected = settings.addressBarPosition == pos,
                            onClick = { browserViewModel.setAddressBarPosition(pos) },
                            label = { Text(pos.displayName) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Restore tabs on start", Modifier.weight(1f))
                    Switch(
                        checked = settings.restoreTabsOnStart,
                        onCheckedChange = { browserViewModel.setRestoreTabsOnStart(it) }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Wallpaper on start page", Modifier.weight(1f))
                    Switch(
                        checked = settings.showWallpaperOnStart,
                        onCheckedChange = { browserViewModel.setShowWallpaperOnStart(it) }
                    )
                }
            }
        }

        item(key = "lock") {
            DashboardCard(title = "DASHBOARD LOCK (OPTIONAL)") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Protect this dashboard with a PIN", Modifier.weight(1f))
                    Switch(checked = wantLock, onCheckedChange = { wantLock = it })
                }
                if (wantLock) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it.filter { c -> c.isDigit() }.take(PinHasher.MAX_PIN_LENGTH) },
                        label = { Text("PIN (${PinHasher.MIN_PIN_LENGTH}-${PinHasher.MAX_PIN_LENGTH} digits)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pinConfirm,
                        onValueChange = { pinConfirm = it.filter { c -> c.isDigit() }.take(PinHasher.MAX_PIN_LENGTH) },
                        label = { Text("Repeat PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null)
                        Text(
                            "Also allow biometric unlock",
                            modifier = Modifier.weight(1f).padding(start = 8.dp)
                        )
                        Switch(checked = wantBiometric, onCheckedChange = { wantBiometric = it })
                    }
                    if (pinError != null) {
                        Text(pinError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item(key = "save_launch") {
            Button(
                onClick = {
                    var ok = true
                    if (wantLock) {
                        if (pin.length < PinHasher.MIN_PIN_LENGTH || pin != pinConfirm) {
                            pinError = "PINs must match and be ${PinHasher.MIN_PIN_LENGTH}+ digits"
                            ok = false
                        } else {
                            dashboardViewModel.setNewPin(pin.toCharArray(), wantBiometric)
                            pin = ""
                            pinConfirm = ""
                        }
                    }
                    if (ok) {
                        dashboardViewModel.completeSetup()
                        onLaunchBrowser()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) { Text("Save and Launch", fontSize = 16.sp) }
            Text(
                "Your setup is saved — next time SAB opens straight into the browser.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ---------------------------------------------------------------------------------- Home

@Composable
fun DashboardHome(
    browserViewModel: BrowserViewModel,
    dashboardViewModel: DashboardViewModel,
    onLaunchBrowser: () -> Unit,
    onOpenSection: (DashboardSection) -> Unit
) {
    val settings by browserViewModel.settings.collectAsStateWithLifecycle()
    val passwordCount by dashboardViewModel.passwordRows.collectAsStateWithLifecycle()
    val totpCount by dashboardViewModel.totpRows.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("SAB Dashboard", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Browser: ${settings.browserMode.displayName} mode · ${settings.themePreset.displayName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { dashboardViewModel.lockNow() }) {
                    Icon(Icons.Filled.Lock, contentDescription = "Lock dashboard")
                }
            }
        }

        item(key = "launch") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        browserViewModel.setBrowserMode(BrowserMode.LITE)
                        onLaunchBrowser()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Open Lite Browser") }
                Button(
                    onClick = {
                        browserViewModel.setBrowserMode(BrowserMode.FULL)
                        onLaunchBrowser()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Open Full Browser") }
            }
        }

        item(key = "mode_switch") {
            DashboardCard(title = "MODE (APPLIES INSTANTLY)") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BrowserMode.entries.forEach { mode ->
                        FilterChip(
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
            }
        }

        item(key = "tools_grid") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolCard(
                    icon = Icons.Filled.Password,
                    title = "Passwords",
                    subtitle = "${passwordCount.size} saved",
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenSection(DashboardSection.PASSWORDS) }
                )
                ToolCard(
                    icon = Icons.Filled.Calculate,
                    title = "Authenticator",
                    subtitle = "${totpCount.size} tokens",
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenSection(DashboardSection.AUTHENTICATOR) }
                )
            }
        }
        item(key = "tools_grid2") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolCard(
                    icon = Icons.Filled.Tune,
                    title = "Settings",
                    subtitle = "UI, privacy, mode",
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenSection(DashboardSection.SETTINGS) }
                )
                ToolCard(
                    icon = Icons.Filled.Shield,
                    title = "Diagnostics",
                    subtitle = "Crashes & repair",
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenSection(DashboardSection.DIAGNOSTICS) }
                )
            }
        }
    }
}

@Composable
private fun ToolCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(14.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DashboardCard(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

// -------------------------------------------------------------------------- PasswordsScreen

@Composable
fun PasswordsScreen(
    dashboardViewModel: DashboardViewModel,
    onCopySensitive: (String, String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val rows by dashboardViewModel.passwordRows.collectAsStateWithLifecycle()
    val revealed by dashboardViewModel.revealedPasswords.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var editRow by remember { mutableStateOf<VaultEntryEntity?>(null) }
    var deleteRow by remember { mutableStateOf<VaultEntryEntity?>(null) }
    var copyWhenRevealed by remember { mutableStateOf<Long?>(null) }

    // Copy as soon as a pending reveal lands.
    LaunchedEffect(revealed) {
        val pending = copyWhenRevealed
        if (pending != null && revealed.containsKey(pending)) {
            revealed[pending]?.let { onCopySensitive("Password", it) }
            copyWhenRevealed = null
        }
    }

    val filtered = remember(rows, query) {
        if (query.isBlank()) rows else rows.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.username.contains(query, ignoreCase = true) ||
                it.url.contains(query, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Passwords", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { showAdd = true }) { Icon(Icons.Filled.Add, "Add password") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            placeholder = { Text("Search title, user or site") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filtered.size, key = { filtered[it].id }) { idx ->
                val row = filtered[idx]
                val strength = PasswordStrength.evaluate(revealed[row.id] ?: "").takeIf { revealed.containsKey(row.id) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .clickable { editRow = row }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(row.title, fontWeight = FontWeight.SemiBold)
                        Text(
                            row.username.ifBlank { row.url },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (strength != null) {
                            Text(
                                "Strength: ${strength.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = when (strength.score) {
                                    4, 3 -> MaterialTheme.colorScheme.primary
                                    2 -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> MaterialTheme.colorScheme.error
                                }
                            )
                        }
                    }
                    IconButton(onClick = {
                        if (revealed.containsKey(row.id)) dashboardViewModel.hidePassword(row.id)
                        else dashboardViewModel.revealPassword(row.id)
                    }) {
                        Icon(
                            if (revealed.containsKey(row.id)) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = "Reveal"
                        )
                    }
                    IconButton(onClick = {
                        val plain = revealed[row.id]
                        if (plain != null) {
                            onCopySensitive("Password", plain)
                        } else {
                            copyWhenRevealed = row.id
                            dashboardViewModel.revealPassword(row.id)
                        }
                    }) { Icon(Icons.Filled.Star, contentDescription = "Copy password") }
                    IconButton(onClick = { deleteRow = row }) { Icon(Icons.Filled.Delete, "Delete") }
                }
            }
            if (filtered.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No passwords saved yet. Tap + to add your first one — everything is encrypted on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showAdd) {
        PasswordEditDialog(
            initial = null,
            onDismiss = { showAdd = false },
            onSave = { title, user, pass, url, notes ->
                dashboardViewModel.addPassword(title, user, pass ?: "", url, notes)
                showAdd = false
            }
        )
    }
    editRow?.let { row ->
        PasswordEditDialog(
            initial = row,
            onDismiss = { editRow = null },
            onSave = { title, user, pass, url, notes ->
                dashboardViewModel.updatePassword(row.id, title, user, pass?.takeIf { it.isNotBlank() }, url, notes)
                editRow = null
            }
        )
    }
    deleteRow?.let { row ->
        AlertDialog(
            onDismissRequest = { deleteRow = null },
            title = { Text("Delete password") },
            text = { Text("Delete \"${row.title}\" permanently?") },
            confirmButton = {
                TextButton(onClick = {
                    dashboardViewModel.deletePassword(row.id)
                    deleteRow = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteRow = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PasswordEditDialog(
    initial: VaultEntryEntity?,
    onDismiss: () -> Unit,
    onSave: (title: String, username: String, password: String?, url: String, notes: String) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(initial?.url ?: "") }
    var notes by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(initial == null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add password" else "Edit password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Username / email") }, singleLine = true)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(if (initial == null) "Password" else "New password (blank = keep)") },
                    visualTransformation = if (showPass) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }) {
                            Icon(if (showPass) Icons.Filled.Visibility else Icons.Filled.VisibilityOff, null)
                        }
                    },
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val strength = PasswordStrength.evaluate(password)
                    Text(
                        if (password.isEmpty()) "" else "Strength: ${strength.label}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { password = generateStrongPassword() }) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(16.dp))
                        Text("Generate")
                    }
                }
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Site (optional)") }, singleLine = true)
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes (optional)") })
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, username, password, url, notes) },
                enabled = title.isNotBlank() && (initial != null || password.isNotBlank())
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private fun generateStrongPassword(length: Int = 18): String {
    val lower = "abcdefghijkmnopqrstuvwxyz"
    val upper = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    val digits = "23456789"
    val symbols = "!@#\$%^&*()-_=+[]{}"
    val all = lower + upper + digits + symbols
    val rnd = SecureRandom()
    val chars = mutableListOf<Char>(
        lower[rnd.nextInt(lower.length)],
        upper[rnd.nextInt(upper.length)],
        digits[rnd.nextInt(digits.length)],
        symbols[rnd.nextInt(symbols.length)]
    )
    repeat(length - chars.size) { chars.add(all[rnd.nextInt(all.length)]) }
    // Fisher–Yates so the guaranteed-class prefix doesn't leak position information.
    for (i in chars.size - 1 downTo 1) {
        val j = rnd.nextInt(i + 1)
        val tmp = chars[i]
        chars[i] = chars[j]
        chars[j] = tmp
    }
    return String(chars.toCharArray())
}

// ------------------------------------------------------------------------ AuthenticatorScreen

@Composable
fun AuthenticatorScreen(
    dashboardViewModel: DashboardViewModel,
    onCopySensitive: (String, String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val rows by dashboardViewModel.totpRows.collectAsStateWithLifecycle()
    val codes by dashboardViewModel.totpCodes.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var deleteRow by remember { mutableStateOf<TotpEntryEntity?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Authenticator", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { showAdd = true }) { Icon(Icons.Filled.Add, "Add token") }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(rows.size, key = { rows[it].id }) { idx ->
                val row = rows[idx]
                val code = codes[row.id]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (row.issuer.isBlank()) row.label else "${row.issuer} · ${row.label}",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            code?.code ?: "······",
                            fontSize = 22.sp,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 2.sp
                        )
                        LinearProgressIndicator(
                            progress = { (code?.secondsRemaining ?: 0) / row.period.toFloat() },
                            modifier = Modifier.fillMaxWidth().height(4.dp)
                        )
                    }
                    IconButton(onClick = {
                        code?.code?.let { onCopySensitive("Verification code", it) }
                    }) { Icon(Icons.Filled.Star, contentDescription = "Copy code") }
                    IconButton(onClick = { deleteRow = row }) { Icon(Icons.Filled.Delete, "Delete") }
                }
            }
            if (rows.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No tokens yet. Tap + and paste an otpauth:// URI from your old authenticator, or enter the Base32 secret manually.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showAdd) {
        TotpAddDialog(
            onDismiss = { showAdd = false },
            onAdd = { label, issuer, secretUri -> dashboardViewModel.addTotp(label, issuer, secretUri) }
        )
    }
    deleteRow?.let { row ->
        AlertDialog(
            onDismissRequest = { deleteRow = null },
            title = { Text("Delete token") },
            text = { Text("Delete \"${row.label}\"? You will lose the ability to generate its codes.") },
            confirmButton = {
                TextButton(onClick = {
                    dashboardViewModel.deleteTotp(row.id)
                    deleteRow = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteRow = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TotpAddDialog(
    onDismiss: () -> Unit,
    onAdd: (label: String, issuer: String, uriOrSecret: String) -> String?
) {
    var label by remember { mutableStateOf("") }
    var issuer by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add authenticator token") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = issuer, onValueChange = { issuer = it }, label = { Text("Issuer (e.g. GitHub)") }, singleLine = true)
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Account (e.g. you@mail.com)") }, singleLine = true)
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text("otpauth:// URI or Base32 secret") },
                    singleLine = true
                )
                if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(
                onClick = { error = onAdd(label, issuer, secret) },
                enabled = secret.isNotBlank()
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// ------------------------------------------------------------------------- diagnostics pane

@Composable
fun DashboardDiagnosticsPane(
    browserViewModel: BrowserViewModel,
    onLaunchBrowser: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val diagnostics by browserViewModel.diagnostics.collectAsStateWithLifecycle()
    val shareScope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(Unit) { browserViewModel.loadDiagnostics() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Diagnostics & Repair", style = MaterialTheme.typography.titleLarge)
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "status") {
                DashboardCard(title = "STATUS") {
                    val d = diagnostics
                    StatusRow("Engine", d?.engineSummary ?: "Not loaded")
                    StatusRow("Boot failures", (d?.bootFailures ?: 0).toString())
                    StatusRow("Safe-mode notice", if (d?.safeModeNotice == true) "pending" else "none")
                    StatusRow("Engine lockout", if (d?.engineLockout == true) "ACTIVE (WebView fallback)" else "off")
                    StatusRow("Secure routing file", if (d?.routingPrefsFilePresent == true) "present" else "absent")
                    StatusRow("Routing mode", d?.routingModeLabel ?: "—")
                }
            }
            item(key = "crash") {
                DashboardCard(title = "LAST CRASH") {
                    val crash = diagnostics?.lastCrash
                    Text(
                        crash?.formatted() ?: "No crash has been recorded",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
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
                    }, modifier = Modifier.fillMaxWidth()) { Text("Share crash report") }

                    Button(onClick = { browserViewModel.enterSafeModeNow() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Start in safe mode (fallback engine)")
                    }
                    OutlinedButton(onClick = { browserViewModel.reEnableGeckoEngine() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Re-enable GeckoView engine")
                    }
                    OutlinedButton(onClick = { browserViewModel.clearDiagnostics() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Clear diagnostics")
                    }
                    OutlinedButton(onClick = onLaunchBrowser, modifier = Modifier.fillMaxWidth()) {
                        Text("Open SAB browser")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.width(150.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}
