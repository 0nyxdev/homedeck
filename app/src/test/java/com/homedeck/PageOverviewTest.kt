package com.homedeck

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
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

    /** With every page there is turned on, each is on the screen, apart from the others and big enough to tap. */
    @Test
    fun everyPageFits() {
        var picked: Page? = null
        rule.setContent { PageOverview(Page.entries, Page.CLOCK, emptyMap(), onPick = { picked = it }, onClose = {}) }
        val at = Page.entries.map { rule.onNodeWithTag("overview-${it.tag}").getUnclippedBoundsInRoot() }
        for (b in at) assertTrue("$b", b.left >= 0.dp && b.top >= 0.dp && b.right <= 960.dp && b.bottom <= 480.dp && b.width >= 150.dp && b.height >= 90.dp)
        for (a in at) for (b in at) assertTrue("$a $b", a === b || a.right <= b.left || b.right <= a.left || a.bottom <= b.top || b.bottom <= a.top)
        println("tiles " + at.map { it.width }.toSet() + " in " + at.map { it.top }.toSet().size + " rows")
        rule.onNodeWithTag("overview-${Page.entries.last().tag}").performClick()
        assertEquals(Page.entries.last(), picked)
    }
}
