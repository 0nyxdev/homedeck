package com.homedeck.games

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.homedeck.media.PcGame
import com.homedeck.media.PcGames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Collections

/** The games page on simulated Android at the Show's screen size, with a library far bigger than the screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [30], qualifiers = "w960dp-h480dp-land-mdpi")
class GamesPageTest {
    init {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()

    private lateinit var jpeg: ByteArray
    private val games = List(600) { PcGame("steam-$it", "Game $it", "Steam", cover = it != 1) }
    private val fetched = Collections.synchronizedList(ArrayList<String>())
    private val started = Collections.synchronizedList(ArrayList<String>())
    private var pcAnswers = true

    @Before
    fun setUp() {
        jpeg = ByteArrayOutputStream().also {
            Bitmap.createBitmap(160, 240, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }.compress(Bitmap.CompressFormat.JPEG, 82, it)
        }.toByteArray()
    }

    private fun state() = GamesState(
        list = { PcGames(true, games) },
        fetchCover = { fetched += it; if (pcAnswers) jpeg else throw IOException("gone") },
        start = { started += it },
        folder = folder.root,
    )

    private fun show(state: GamesState, onPage: () -> Boolean = { true }) {
        rule.setContent { GamesPage(state, onPage) }
        rule.waitForIdle()
    }

    private fun settle(count: Int) {
        rule.waitUntil(10_000) { fetched.size >= count }
        still()
    }

    /** Long enough after a scroll for the labels to be there. */
    private fun still() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    @Test
    fun aRestartOpensWithTheLastList() {
        val file = java.io.File(folder.root, "list.json")
        fun state() = GamesState({ PcGames(true, listOf(PcGame("1", "One"))) }, { null }, {}, java.io.File(folder.root, "covers"), file)
        kotlinx.coroutines.runBlocking { state().refresh() }
        org.junit.Assert.assertEquals(listOf("One"), state().games.map { it.name })
    }

    @Test
    fun coversLoadFromTheScreenOutwardsAndNotTheWholeLibrary() {
        show(state())
        settle(100)
        // Copied, as more may still arrive. Two load at a time, so one from the next row can slip in between.
        val order = synchronized(fetched) { fetched.toList() }.map { it.removePrefix("steam-").toInt() }
        assertTrue("those on screen first: $order", order.take(11 + 1).containsAll((0 until 12).toSet() - 1))
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertTrue("then a few screens ahead, not ${fetched.size}", fetched.size < 150)
        val all = synchronized(fetched) { fetched.toList() }
        assertEquals("each once", all.size, all.toSet().size)
    }

    @Test
    fun nothingLoadsUntilThePageIsShown() {
        show(state(), onPage = { false })
        rule.mainClock.advanceTimeBy(5_000)
        rule.waitForIdle()
        assertTrue(fetched.isEmpty())
    }

    /** Really drawn, before and after scrolling: what is on screen is the covers, not empty cards or a crash. */
    @Test
    fun theCoversAreOnTheScreen() {
        val state = state()
        show(state)
        settle(60)
        fun blueAt(x: Int, y: Int): Boolean {
            val view = rule.activity.window.decorView
            val shot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(android.graphics.Canvas(shot)) }
            return shot.getPixel(x, y).let { Color.blue(it) > 200 && Color.red(it) < 60 }
        }
        assertTrue("first game", blueAt(100, 150))
        assertFalse("the second has no picture", blueAt(200, 80))
        assertEquals("one gap between the two rows", 12, (150..350).count { !blueAt(100, it) })
        repeat(3) { rule.onNodeWithTag("games-grid").performTouchInput { swipeUp(durationMillis = 120) } }
        still()
        // Covers load on threads of their own, in real time.
        rule.waitUntil("covers after scrolling", 10_000) { (100..300 step 10).count { blueAt(100, it) } > 12 }
    }

    @Test
    fun aTapStartsTheGameUnderTheFinger() {
        show(state())
        settle(20)
        rule.onNodeWithContentDescription("Game 8").assertIsDisplayed()
        rule.onNodeWithTag("games-grid").performTouchInput { down(Offset(350f, 300f)); up() } // second row, third column
        rule.waitForIdle()
        assertEquals(listOf("steam-8"), started)
    }

    @Test
    fun aTapAfterScrollingStartsTheGameNowThere() {
        show(state())
        settle(20)
        repeat(3) { rule.onNodeWithTag("games-grid").performTouchInput { swipeUp(durationMillis = 120) } }
        still()
        val far = (60 until 600).first { i -> runCatching { rule.onNodeWithContentDescription("Game $i").assertIsDisplayed() }.isSuccess }
        rule.onNodeWithContentDescription("Game ${far + 7}").performTouchInput { down(center); up() }
        rule.waitForIdle()
        assertEquals(listOf("steam-${far + 7}"), started)
        assertTrue(runCatching { rule.onNodeWithContentDescription("Game 0").assertIsDisplayed() }.isFailure)
    }

    @Test
    fun coversComeBackFromDiskAfterARestart() {
        var state by mutableStateOf(state())
        rule.setContent { GamesPage(state) { true } }
        rule.waitUntil(60_000) { (0..111).all { state.tile(games[it]) != null } } // all it loads ahead
        still()
        fetched.clear()
        pcAnswers = false

        rule.runOnUiThread { state = state() } // as after a restart: nothing in memory
        rule.waitForIdle()
        rule.waitUntil(30_000) { state.tile(games[0]) != null && state.tile(games[60]) != null }
        assertTrue(state.tile(games[0]) is Tile.Cover && state.tile(games[60]) is Tile.Cover)
        assertTrue("none asked for again: $fetched", fetched.isEmpty())
    }

    @Test
    fun coversOfGamesThatAreGoneAreDeleted() {
        val stale = folder.newFile("0123")
        val saving = folder.newFile(GamesState.fileName("steam-599") + ".part") // too far down to be loaded here
        show(state())
        settle(20)
        assertFalse(stale.exists())
        assertTrue("one being saved is left alone", saving.exists())
    }

    @Test
    fun aGameWithoutAPictureShowsItsNameAndOneThatFailedIsTriedAgain() {
        pcAnswers = false
        val state = state()
        show(state)
        settle(11)
        rule.waitUntil(5_000) { state.tile(games[0]) != null }
        assertTrue(state.tile(games[0]) is Tile.Name)
        assertTrue(state.tile(games[1]) is Tile.Name)
        pcAnswers = true
        rule.mainClock.advanceTimeBy(61_000)
        rule.waitUntil(10_000) { state.tile(games[0]) is Tile.Cover }
        assertTrue("it has none", state.tile(games[1]) is Tile.Name)
        assertTrue("steam-1" !in fetched)
    }

    @Test
    fun tilesAreWhereTheyAreDrawn() {
        val layout = GameLayout(width = 896, gap = 12, count = 20)
        for (i in 0 until 20) layout.place(i).let { assertEquals(i, layout.at(it.x + 5f, it.y + 5f)) }
        assertNull("between two tiles", layout.at(layout.tile.width + 6f, 5f))
        assertNull("past the last", layout.place(19).let { layout.at(it.x + layout.tile.width + 20f, it.y + 5f) })
        assertNull(layout.at(-1f, 5f))
        assertEquals(0 until 12, layout.visible(0, 300))
        assertEquals("both cut-off rows", 0 until 18, layout.visible(20, 460))
        assertEquals(18 until 20, layout.visible(3 * (layout.tile.height + 12), 460))
        assertTrue(GameLayout(896, 12, 0).visible(0, 460).isEmpty())
        assertEquals(4 * (layout.tile.height + 12), layout.height)
    }
}
