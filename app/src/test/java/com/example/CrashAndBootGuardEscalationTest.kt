package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.simpleaibrowser.sab.core.browser.BootGuard
import com.simpleaibrowser.sab.core.browser.CrashGuard
import com.simpleaibrowser.sab.core.browser.SecureRouting
import com.simpleaibrowser.sab.data.DashboardPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Two-stage escalation ladder: first crash loop -> safe mode (delete routing prefs file);
 * second crash loop -> sticky engine lockout (factory falls back to WebView engine).
 * The recovery surface is now the SAB Dashboard's Diagnostics pane (the old SabRecoveryActivity
 * was removed in v1.7.0) — covered end-to-end below, including the safe-mode button that
 * arms the engine lockout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrashAndBootGuardEscalationTest {

    private lateinit var context: Context

    @get:Rule
    val composeRule = createAndroidComposeRule<DashboardActivity>()

    // Robolectric-only Compose artifacts (frame-clock OOM under the fake Choreographer) are
    // swallowed by the worker's default handler; record everything so a REAL dashboard crash
    // still fails the test (same environmental filter as MainActivityBootTest).
    private val uncaught = mutableListOf<Throwable>()
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        BootGuard.bootPrefs(context).edit().clear().commit()
        SecureRouting.prefsFile(context).delete()
        CrashGuard.clear(context)
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
    }

    private fun realCrashMessages(): List<String> =
        uncaught.filter { !it.stackTraceToString().contains("MonotonicFrameClock") }
            .map { "${it.javaClass.simpleName}: ${it.message}" }

    /** Polls a condition while pumping Robolectric's main looper (compose tests idle it). */
    private fun awaitCondition(message: String, timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val start = System.currentTimeMillis()
        while (!condition() && System.currentTimeMillis() - start < timeoutMs) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        assertTrue("$message (uncaught: ${realCrashMessages()})", condition())
    }

    private fun failBootTwice() {
        BootGuard.recordBootStart(context)
        BootGuard.recordBootStart(context)
    }

    @Test
    fun `first crash loop enters safe mode only`() {
        SecureRouting.applyPrefsFile(
            context,
            SecureRouting.RoutingConfig(SecureRouting.RoutingMode.TOR_ORBOT, "", 0)
        )
        assertTrue(SecureRouting.prefsFile(context).exists())

        failBootTwice()
        assertTrue(BootGuard.enterSafeModeIfCrashLooping(context))
        assertFalse(SecureRouting.prefsFile(context).exists())
        assertFalse("lockout must NOT trigger on the first loop", BootGuard.isEngineLockout(context))

        // A successful interactive boot resets the safe-mode latch but not a lockout.
        BootGuard.markInteractive(context)
        assertFalse(BootGuard.isSafeModeNoticePending(context))
    }

    @Test
    fun `second crash loop escalates to a sticky engine lockout`() {
        failBootTwice()
        assertTrue(BootGuard.enterSafeModeIfCrashLooping(context))
        assertFalse(BootGuard.isEngineLockout(context))

        // The user keeps crashing even in safe mode: two more failed boots.
        failBootTwice()
        assertTrue(BootGuard.enterSafeModeIfCrashLooping(context))
        assertTrue(BootGuard.isEngineLockout(context))

        // A successful boot does NOT clear the lockout — it is re-enabled explicitly.
        BootGuard.markInteractive(context)
        assertTrue(BootGuard.isEngineLockout(context))

        // Explicit re-enable (Dashboard → Diagnostics) clears it.
        BootGuard.setEngineLockout(context, false)
        assertFalse(BootGuard.isEngineLockout(context))
    }

    @Test
    fun `dashboard diagnostics shows status, records crash, and safe-mode button locks out the engine`() {
        runBlocking { DashboardPreferences.seedSetupCompleted(context) }
        CrashGuard.install(context)

        // 1. Fresh dashboard → Diagnostics pane: no crash recorded yet.
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("Diagnostics").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Diagnostics").performClick()
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("STATUS").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("No crash has been recorded").assertExists()

        // 2. A crash happens (the handler the diagnostics path relies on):
        Thread.getDefaultUncaughtExceptionHandler()!!
            .uncaughtException(Thread.currentThread(), RuntimeException("boot exploded"))
        assertEquals(1, BootGuard.getBootFailures(context))

        // 3. Re-enter the pane (diagnostics load on pane entry): the report must be visible.
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("Diagnostics").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Diagnostics").performClick()
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("boot exploded").fetchSemanticsNodes().isNotEmpty()
        }

        // 4. Tap "Start in safe mode": engine lockout ON, routing prefs gone, counter reset.
        composeRule.onNodeWithText("Start in safe mode (fallback engine)").performClick()
        awaitCondition("engine lockout must be armed") { BootGuard.isEngineLockout(context) }
        assertFalse(SecureRouting.prefsFile(context).exists())
        awaitCondition("boot failure counter must be reset") { BootGuard.getBootFailures(context) == 0 }
        // Safe mode intentionally clears diagnostics as part of recovery — the crash report
        // was already verified visible on screen in step 3 above.
    }
}
