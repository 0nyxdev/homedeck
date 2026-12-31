package com.homedeck

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [30], qualifiers = "w960dp-h480dp-land-mdpi")
class PageLayerTest {
    init {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Every page paints far past all its edges; only its own colour may be seen on it. */
    @Test
    fun noPageShowsOnAnother() {
        val colours = listOf(Color.Red, Color.Green, Color.Blue)
        val pager = PagerState(1) { colours.size }
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 2) { page ->
                    Box(PageLayer) {
                        Box(Modifier.fillMaxSize().drawBehind { drawRect(colours[page], Offset(-size.width, -size.height), Size(size.width * 3, size.height * 3)) })
                    }
                }
            }
        }
        for (page in colours.indices) {
            rule.runOnUiThread { runBlocking { pager.scrollToPage(page) } }
            rule.waitForIdle()
            assertEquals("page $page", List(5) { colours[page].toArgb() }, seen(0f, .01f, .5f, .99f, 1f))
        }
        // Halfway through a swipe each keeps to its half.
        rule.runOnUiThread { runBlocking { pager.scrollToPage(0, .5f - .0001f) } }
        rule.waitForIdle()
        assertEquals(listOf(Color.Red, Color.Red, Color.Green, Color.Green).map { it.toArgb() }, seen(0f, .49f, .51f, 1f))
    }

    private fun seen(vararg across: Float): List<Int> {
        val view = rule.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(picture)) }
        return across.map { picture.getPixel(((picture.width - 1) * it).toInt(), picture.height / 2) }
    }
}
