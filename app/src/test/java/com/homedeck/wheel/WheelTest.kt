package com.homedeck.wheel

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.homedeck.media.PcClient
import com.homedeck.media.PcPairing
import com.homedeck.media.WheelRound
import com.homedeck.media.WheelSeat
import com.homedeck.media.WheelSlice
import com.homedeck.media.WheelView
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [30], qualifiers = "w960dp-h480dp-land-mdpi")
class WheelTest {
    init {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val client = PcClient(PcPairing.parse("https://127.0.0.1:1/|${"a".repeat(64)}|${"b".repeat(64)}")!!)
    private var clock = 100_000L
    private val people = listOf(WheelSeat("a", "Ann", here = true, online = true), WheelSeat("b", "Bob", here = true, online = true), WheelSeat("c", "Cat", here = true, online = true))
    private val games = List(7) { WheelSlice("g$it", "Game $it") }

    /** The wheel never stops moving, so the test's clock is wound by hand. */
    private fun waitFor(text: String) {
        repeat(100) {
            if (rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            rule.mainClock.advanceTimeBy(100)
            Thread.sleep(10)
        }
        throw AssertionError("$text never came up")
    }

    private fun view(round: WheelRound?, me: String = "a") = WheelView(me, true, people, games, round)
    private fun round(n: String, pick: Int? = null, votes: Map<String, Boolean> = emptyMap(), outcome: Boolean? = null, age: Long = 0, launch: String = "") =
        WheelRound(n, age, listOf("a", "b", "c"), "b", pick = pick, votes = votes, outcome = outcome, launch = launch)

    @Test
    fun everySpinStopsOnTheChosenGame() {
        for (count in listOf(1, 2, 7, 30, 200)) for (pick in setOf(0, count / 2, count - 1)) for (from in listOf(0f, 123.4f, -250f, 9_000f)) for (land in listOf(.12f, .5f, .87f)) {
            assertEquals("$count $pick $from $land", pick, sliceAt(spinAngle(SPIN_MS, from, pick, land, count), count))
        }
    }

    @Test
    fun theSpinStartsWhereTheWheelWasAndSlowsToAStop() {
        val at = { ms: Long -> spinAngle(ms, 40f, 3, .5f, 7) }
        assertEquals(40f, at(0), .01f)
        assertTrue("pulls back first", at(170) < 40f)
        val speeds = (500L until SPIN_MS step 250).map { at(it + 250) - at(it) }
        assertTrue("never speeds up again or turns back: $speeds", speeds.zipWithNext().all { (a, b) -> b <= a + .01f && b >= 0 })
        assertTrue("barely moving at the end", speeds.last() < 2f)
        assertTrue(abs(at(SPIN_MS) - at(SPIN_MS + 5_000)) < .001f)
    }

    @Test
    fun thePointerIsPushedByAPegSnapsPastTheMiddleAndSettles() {
        val flapper = Flapper()
        var now = 1_000L
        fun step(across: Float) = flapper.bend(now, across, 30).also { now += 16 }
        val pushed = (0..20).map { step(5.4f - it * .019f) }
        assertTrue("pushed further and further", pushed.last() > 25 && pushed.zipWithNext().all { (a, b) -> b >= a - .01f })
        val free = List(120) { step(4.8f) }
        assertTrue("swings past", free.min() < -5)
        assertEquals("comes to rest", 0f, free.last(), .5f)
    }

    @Test
    fun thePointerFlicksAsTheSliceChanges() {
        for (count in listOf(2, 7, 30, 100)) {
            val flapper = Flapper()
            val at = List(300) { 5.5f - it * .01f }
            val bends = at.mapIndexed { i, a -> flapper.bend(1_000L + i * 16, a, count) }
            for (i in 1 until at.size) {
                val changed = kotlin.math.floor(at[i]) != kotlin.math.floor(at[i - 1])
                if (changed) assertTrue("$count: bent until the slice changes", bends[i - 1] > 10 && bends[i - 1] >= bends[i - 2])
                if (changed && i + 4 < at.size) assertTrue("$count: and off it right after", bends[i + 4] < bends[i - 1] / 2)
            }
        }
    }

    @Test
    fun drawingANameEndsOnTheSpinner() {
        for (count in 1..6) for (chosen in 0 until count) assertEquals(chosen, drawnName(DRAW_MS, chosen, count))
    }

    @Test
    fun scenesFollowTheTime() {
        assertEquals(Scene.LOBBY, scene(null, 0))
        assertEquals(Scene.DRAW, scene(round("1"), 0))
        assertEquals(Scene.READY, scene(round("1"), DRAW_MS))
        assertEquals(Scene.SPIN, scene(round("2", 1), 0))
        assertEquals(Scene.REVEAL, scene(round("2", 1, outcome = true), REVEAL_MS))
        assertEquals(Scene.VOTE, scene(round("2", 1), VOTE_MS))
        assertEquals(Scene.PASSED, scene(round("2", 1, outcome = true), VOTE_MS))
        assertEquals(Scene.FAILED, scene(round("2", 1, outcome = false), VOTE_MS))
    }

    @Test
    fun aRoundThatOnlyRanOutOfTimeDoesNotSpinAgain() {
        val state = WheelState(client, now = { clock })
        state.take(view(round("1")))
        clock += 5_000
        state.take(view(round("2", 4)))
        assertEquals("starts now", clock, state.since)
        clock += 45_000
        state.take(view(round("3", 4, mapOf("a" to true), outcome = true)))
        assertEquals(Scene.PASSED, scene(state.view!!.round, clock - state.since))
        assertEquals(Scene.PASSED, scene(state.view!!.round, clock - state.since))
        assertEquals(4, sliceAt(state.angle(clock), games.size))
    }

    @Test
    fun readsWhatTheCompanionSends() {
        val json = """{"me":"a","group":true,"people":[{"id":"a","name":"Ann","here":true,"online":true}],"slices":[{"id":"g","name":"Monaco","steam":113020}],
            "round":{"n":"4-abcd","ageMs":120,"players":["a"],"spinner":"a","canSpin":false,"pick":0,"land":0.4,"votes":{"a":true},"voteMs":45000,"outcome":true,"decidedMs":5,"launch":"store"}}"""
        val v = Json { ignoreUnknownKeys = true }.decodeFromString<WheelView>(json)
        assertEquals("Ann", v.myName)
        assertEquals(true, v.round!!.outcome)
    }

    @Test
    fun aRestartOpensWithTheLastWheelButNotItsRound() {
        val file = java.io.File.createTempFile("wheel", ".json").apply { delete(); deleteOnExit() }
        fun state() = WheelState(client, saved = file) { view(round("2", 1)) }
        val first = state()
        assertEquals("nothing known yet", true, first.loading)
        kotlinx.coroutines.runBlocking { first.refresh() }
        val again = state()
        assertEquals(games, again.view?.slices)
        assertEquals(null, again.view?.round)
        assertEquals("nobody but this Show is known to be there", listOf("a"), again.view?.people?.filter { it.here }?.map { it.id })
    }

    /** The page as a player taps through it, against a companion that does what it is told. */
    @Test
    fun playsARoundThrough() {
        val asked = ArrayList<String>()
        var now = view(null)
        val state = WheelState(client) { action ->
            if (action != null) asked += action
            when (action) {
                "start" -> now = view(round("1", age = DRAW_MS).copy(spinner = "a", canSpin = true))
                "spin" -> now = view(round("2", 1, age = VOTE_MS))
                "no" -> now = view(round("2", 1, mapOf("a" to false, "b" to false), outcome = false, age = VOTE_MS))
                "finish" -> now = view(null)
            }
            now
        }
        rule.mainClock.autoAdvance = false
        rule.setContent { WheelPage(state, onPage = { true }) }
        fun tap(text: String) {
            waitFor(text)
            rule.onNodeWithText(text).performClick()
        }
        waitFor("Ann")
        tap("Start")
        tap("SPIN")
        tap("No, spin again")
        waitFor("Voted down")
        now = view(round("5", 2, mapOf("a" to true, "c" to true), outcome = true, age = VOTE_MS, launch = "installed"))
        waitFor("Launch")
        tap("Done")
        waitFor("Start")
        assertEquals(listOf("start", "spin", "no", "finish"), asked)
    }

    @Test
    fun pullingTheEdgeDownSpinsAndANudgeDoesNot() {
        val asked = ArrayList<String>()
        val state = WheelState(client) { action ->
            if (action != null) asked += action
            view(round("1", age = DRAW_MS).copy(spinner = "a", canSpin = true))
        }
        rule.mainClock.autoAdvance = false
        rule.setContent { WheelPage(state, onPage = { true }) }
        waitFor("SPIN")
        // Slowly, so it isn't a flick.
        fun pull(by: Float) {
            rule.onRoot().performTouchInput {
                down(Offset(510f, 200f))
                repeat(20) { moveBy(Offset(0f, by / 20), delayMillis = 50) }
                up()
            }
            rule.mainClock.advanceTimeBy(200)
            Thread.sleep(50)
            rule.mainClock.advanceTimeBy(200)
        }
        pull(-120f)
        pull(30f)
        assertEquals(emptyList<String>(), asked)
        pull(120f)
        assertEquals(listOf("spin"), asked)
    }

    @Test
    fun someoneWithoutANameIsAskedForItFirst() {
        val state = WheelState(client) { WheelView("a", slices = games, people = listOf(WheelSeat("a", here = true))) }
        rule.mainClock.autoAdvance = false
        rule.setContent { WheelPage(state, onPage = { true }) }
        waitFor("Who's playing?")
        rule.onNodeWithText("That's me").assertIsDisplayed()
    }
}
