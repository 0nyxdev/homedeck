package com.homedeck

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.homedeck.settings.Settings
import com.homedeck.settings.SettingsRepository
import com.homedeck.settings.applyRemoteEdits
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Launches MainActivity and swipes through the four pages. Each page is found by its test tag
 * (panel-pc, panel-clock, panel-glucose, panel-quick) and must be displayed after each swipe.
 * Onboarding is marked complete first; a fresh install would otherwise show the setup wizard.
 */
@RunWith(AndroidJUnit4::class)
class MainPagerTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun completeOnboarding() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        SettingsRepository(context).save(Settings(onboardingComplete = true))
    }

    @After
    fun close() {
        scenario?.close()
    }

    private fun shown(tag: String): Boolean =
        runCatching { rule.onNodeWithTag(tag).assertIsDisplayed() }.isSuccess

    @Test
    fun launchesAndSwipesAcrossAllPages() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(timeoutMillis = 5_000) { shown("panel-clock") }

        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitUntil(timeoutMillis = 5_000) { shown("panel-glucose") }

        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitUntil(timeoutMillis = 5_000) { shown("panel-quick") }

        rule.onRoot().performTouchInput { swipeRight() }
        rule.waitUntil(timeoutMillis = 5_000) { shown("panel-glucose") }
        rule.onNodeWithTag("panel-glucose").assertIsDisplayed()

        // The PC page sits left of the clock.
        rule.onRoot().performTouchInput { swipeRight() }
        rule.waitUntil(timeoutMillis = 5_000) { shown("panel-clock") }
        rule.onRoot().performTouchInput { swipeRight() }
        rule.waitUntil(timeoutMillis = 5_000) { shown("panel-pc") }
    }

    /** Skipping glucose in setup asks first, then leaves out its page; turning it on later reopens setup for the login. */
    @Test
    fun glucoseCanBeSkippedAndTurnedOnLater() {
        val repo = SettingsRepository(InstrumentationRegistry.getInstrumentation().targetContext)
        runBlocking { repo.save(Settings()) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val text = { t: String -> rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(5_000) { text("Set up glucose?") }
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithText("Go back").performClick()
        assertTrue(text("Set up glucose?"))
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithText("Skip glucose").performClick()

        rule.waitUntil(5_000) { shown("panel-clock") }
        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitUntil(5_000) { shown("panel-quick") }
        assertFalse(text("GLUCOSE ALARMS"))

        runBlocking { repo.save(applyRemoteEdits(repo.settings.first(), mapOf("glucoseEnabled" to "true")).getOrThrow()) }
        rule.waitUntil(5_000) { text("Set up glucose?") }
    }

    @Test
    fun sevenClockTapsShowPongusUntilSwiped() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(timeoutMillis = 5_000) { shown("panel-clock") }
        val pongus = { rule.onAllNodesWithContentDescription("Pongus").fetchSemanticsNodes().isNotEmpty() }

        rule.onNodeWithTag("panel-clock").performTouchInput { repeat(6) { click(); advanceEventTime(100) } }
        rule.waitForIdle()
        assertFalse(pongus())
        rule.onNodeWithTag("panel-clock").performTouchInput { click() }
        rule.waitUntil(timeoutMillis = 5_000) { pongus() }

        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitUntil(timeoutMillis = 5_000) { !pongus() }
        // The swipe went to Pongus, not the pages behind.
        assertTrue(shown("panel-clock"))
    }
}
