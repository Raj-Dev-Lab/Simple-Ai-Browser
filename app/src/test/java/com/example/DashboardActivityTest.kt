package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.simpleaibrowser.sab.data.DashboardPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * First-run flow end-to-end (v1.7.0 SAB Dashboard): fresh install + launcher tap -> the
 * setup wizard shows (theme/mode/lock), "Save and Launch" persists setup completion and
 * opens the browser. Robolectric starts with empty DataStore files, so no seeding here —
 * the activity must decide it is in setup mode on its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DashboardActivityTest {

    private lateinit var context: Context

    @get:Rule
    val composeRule = createAndroidComposeRule<DashboardActivity>()

    private val uncaught = mutableListOf<Throwable>()
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
    }

    private fun realCrashMessages(): List<String> =
        uncaught.filter { !it.stackTraceToString().contains("MonotonicFrameClock") }
            .map { "${it.javaClass.simpleName}: ${it.message}" }

    private fun awaitCondition(message: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val start = System.currentTimeMillis()
        while (!condition() && System.currentTimeMillis() - start < timeoutMs) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        assertTrue("$message (uncaught: ${realCrashMessages()})", condition())
    }

    @Test
    fun `first run shows the wizard and save-and-launch completes setup and starts the browser`() {
        assertTrue("precondition: setup must be incomplete", !DashboardPreferences.isSetupCompletedBlocking(context))

        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("Welcome to SAB").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Save and Launch").assertExists()

        composeRule.onNodeWithText("Save and Launch").performClick()

        // Run the delayed browser launch (postDelayed on the main looper) and wait for the
        // setup flag to land.
        Shadows.shadowOf(Looper.getMainLooper()).scheduler.advanceToLastPostedRunnable()
        awaitCondition("setup must be marked complete") {
            DashboardPreferences.isSetupCompletedBlocking(context)
        }

        val started = Shadows.shadowOf(composeRule.activity).nextStartedActivity
        assertEquals(
            "Save and Launch must start the browser",
            MainActivity::class.java.name,
            started?.component?.className
        )
    }

    @Test
    fun `second launch with setup complete shows the dashboard home instead of the wizard`() {
        kotlinx.coroutines.runBlocking { DashboardPreferences.seedSetupCompleted(context) }

        // Re-create the activity: the compose rule already launched it once (in setUp of the
        // rule); recreate() re-runs onCreate against the now-completed setup state.
        composeRule.activityRule.scenario.recreate()

        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("SAB Dashboard").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Open Full Browser").assertExists()
        composeRule.onNodeWithText("Open Lite Browser").assertExists()
    }
}
