package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.simpleaibrowser.sab.core.browser.IncognitoShield
import com.simpleaibrowser.sab.ui.viewmodel.BrowserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression test for the v1.6.0–v1.6.2 startup NPE (device crash report 2026-11-29,
 * "MutableStateFlow.setValue on a null object reference" at BrowserViewModel.kt:1552).
 *
 * Root cause: androidx viewModelScope uses Dispatchers.Main.immediate — on a real Android
 * main thread the init{} collectors execute synchronously DURING ViewModel construction,
 * inside kotlinx-coroutines' unconfined event loop. Any state property declared AFTER the
 * init block still has a null backing field there; the Incognito Auto-Shield collector wrote
 * to _incognitoShield (declared ~1200 lines below init) and killed every real launch.
 *
 * Test mechanics: an unconfined Main reproduces the device's synchronous construction, and —
 * critically — a RECORDING UncaughtExceptionHandler is installed first. Coroutine
 * exceptions during construction are delivered to that handler instead of being rethrown
 * (the device kills the process via the same handler, which is what produced the user's
 * crash report; a bare JVM just prints and moves on, which is exactly how this bug stayed
 * invisible to the whole test suite for three releases).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserViewModelConstructionTest {

    private val uncaught = mutableListOf<Throwable>()
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Before
    fun installDeviceLikeEnvironment() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
    }

    @After
    fun restoreEnvironment() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        Dispatchers.resetMain()
    }

    @Test
    fun `construction on the main thread runs init collectors without crashing`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = BrowserViewModel(app)

        assertTrue(
            "ViewModel construction must not leak uncaught exceptions (startup crash on device): " +
                uncaught.joinToString { "${it.javaClass.simpleName}: ${it.message ?: ""}" },
            uncaught.isEmpty()
        )
        assertEquals(
            "Shield state must be initialized and idle after construction",
            IncognitoShield.ShieldPhase.Idle,
            viewModel.incognitoShieldState.value
        )
    }
}
