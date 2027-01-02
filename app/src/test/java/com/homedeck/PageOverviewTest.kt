package com.homedeck

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.homedeck.settings.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [30], qualifiers = "w960dp-h480dp-land-mdpi")
class PageOverviewTest {
    init {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var picked: Page? = null

    private fun show(pages: List<Page>, current: Page) =
        rule.setContent { PageOverview(pages, current, emptyMap(), onPick = { picked = it }, onClose = {}) }

    private fun more() = rule.onAllNodesWithTag("overview-more").fetchSemanticsNodes().size

    @Test
    fun nineFitWithoutAnArrow() {
        show(Page.entries.take(9), Page.CLOCK)
        for (page in Page.entries.take(9)) rule.onNodeWithTag("overview-${page.tag}").assertIsDisplayed()
        assertEquals(0, more())
    }

    @Test
    fun theArrowGoesToTheRowBelow() {
        assertTrue(Page.entries.size > 9)
        val last = Page.entries.last()
        show(Page.entries, Page.CLOCK)
        rule.onNodeWithTag("overview-${last.tag}").assertIsNotDisplayed()
        rule.onNodeWithTag("overview-more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("overview-${last.tag}").assertIsDisplayed()
        assertEquals("no more below", 0, more())
        rule.onNodeWithTag("overview-${last.tag}").performClick()
        assertEquals(last, picked)
    }

    @Test
    fun itOpensWhereYouAre() {
        show(Page.entries, Page.entries.last())
        rule.waitForIdle()
        rule.onNodeWithTag("overview-${Page.entries.last().tag}").assertIsDisplayed()
    }
}
