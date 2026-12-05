package com.homedeck

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.homedeck.settings.Settings
import com.homedeck.settings.SettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Launches MainActivity and swipes through the three pages. No test tags exist in the UI, so each
 * page is identified by the text it shows. If the layouts change, update [pageText].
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

    private fun pageText(): String = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode().allText().joinToString("|")

    private fun SemanticsNode.allText(): List<String> =
        (config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()) +
            children.flatMap { it.allText() }

    @Test
    fun launchesAndSwipesAcrossThreePages() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
        val page0 = pageText()

        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitForIdle()
        val page1 = pageText()

        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitForIdle()
        val page2 = pageText()

        assertNotEquals("page 0 and 1 should differ", page0, page1)
        assertNotEquals("page 1 and 2 should differ", page1, page2)
        assertNotEquals("page 0 and 2 should differ", page0, page2)

        rule.onRoot().performTouchInput { swipeRight() }
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 5_000) { pageText() == page1 }
        assertEquals("swipe back returns to page 1", page1, pageText())
    }
}
