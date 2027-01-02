package com.homedeck.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PetTest {
    private val hour = 3_600_000L
    private val rex = Pet("Rex", Breed.SAUSAGE, food = 1f, love = 1f, at = 100 * hour)

    @Test
    fun `it gets hungry, and food and love help`() {
        val later = 109 * hour
        assertTrue(rex.mood(110 * hour, false).startsWith("Hungry"))
        assertEquals(.25f, rex.now(later).food, .01f)
        assertEquals(.6f, rex.fed(later).food, .01f)
        assertEquals(.725f, rex.petted(later).love, .01f)
        assertEquals(0f, rex.now(900 * hour).food, 0f)
        assertEquals("a clock set back costs nothing", 1f, rex.now(1).food, 0f)
        assertTrue(rex.full(100 * hour))
    }

    @Test
    fun `it naps when tucked in, and sleeps at night unless someone plays with it`() {
        val nap = rex.tuckedIn(100 * hour)
        assertTrue(nap.asleep(100 * hour + 1, false))
        assertFalse(nap.asleep(101 * hour, false))
        assertFalse(nap.petted(100 * hour + 1).asleep(100 * hour + 2, false))
        assertFalse(rex.asleep(110 * hour, false))
        assertTrue(rex.asleep(110 * hour, true))
        assertFalse(rex.woken(110 * hour).asleep(110 * hour + 1_000, true))
        assertFalse("nor for ever, after the clock was set back", nap.asleep(1, false))
    }

    @Test
    fun `it is the same after a restart, and a broken file is no pet`() {
        val cosy = rex.copy(bed = Bed.COUCH, rug = Rug.HEART, extra = Extra.LAMP, hat = Hat.CROWN)
        assertEquals(cosy, petFrom(cosy.saved()))
        assertEquals("furniture from a later version", Bed.BASKET, petFrom(cosy.saved().replace("COUCH", "HAMMOCK"))!!.bed)
        assertNull(petFrom("{\"name\":"))
        assertNull(petFrom("{\"name\":\"Rex\",\"breed\":\"DRAGON\"}"))
    }

    @Test
    fun `lamps come on in the evening, and it is only dark late at night`() {
        assertEquals(listOf(Light.NIGHT, Light.DAY, Light.DAY, Light.EVENING, Light.EVENING, Light.NIGHT), listOf(6, 7, 16, 17, 22, 23).map(::lightAt))
    }

    private class Play(val breed: Breed = Breed.SAUSAGE, val scene: PetScene = PetScene(Random(4))) {
        var now = 0L
        fun run(ms: Long, asleep: Boolean = false, each: () -> Unit = {}) { repeat((ms / 100).toInt()) { now += 100; scene.tick(now, asleep, breed); each() } }
    }

    @Test
    fun `it is stroked by touching it, not the room around it`() = with(Play().scene) {
        assertTrue(touched(x + PET_W / 2, 60f, Bed.BASKET))
        assertFalse(touched(x + PET_W / 2, 10f, Bed.BASKET))
        assertFalse(touched(x + PET_W + 2, 60f, Bed.BASKET))
    }

    @Test
    fun `every noise is heard, doesn't crackle, and starts and ends softly`() {
        for (noise in Noise.entries) {
            val made = noise.make()
            assertTrue("$noise", made.maxOf { kotlin.math.abs(it.toInt()) } in 3_000..12_000)
            assertTrue("$noise", kotlin.math.abs(made.first().toInt()) < 200 && kotlin.math.abs(made.last().toInt()) < 200)
            assertTrue("$noise", made.size < 6 * 44_100)
        }
    }

    @Test
    fun `cats don't bark and dogs don't meow`() {
        fun all(breed: Breed) = (hello(breed) + stroked(breed) + rubbed(breed) + chasing(breed) + begging(breed)).toSet()
        val (cats, dogs) = Breed.entries.partition { it.cat }
        assertEquals(emptySet<Noise>(), cats.flatMap(::all).toSet() intersect dogs.flatMap(::all).toSet())
    }

    @Test
    fun `it never dies, however long it is left`() {
        val back = petFrom(rex.now(100_000 * hour).saved())!!
        assertTrue(back.mood(100_000 * hour, false).startsWith("Hungry"))
        assertTrue(back.fed(100_000 * hour).food > .3f)
    }

    @Test
    fun `it walks to its bowl, eats and is happy`() {
        for (breed in Breed.entries) with(Play(breed)) {
            val seen = mutableSetOf<Doing>()
            scene.feed(breed, now)
            run(8_000) { seen += scene.doing; if (scene.doing == Doing.EAT) assertEquals(BOWL_X - 5f, scene.x + breed.eatX, 0f) }
            assertTrue("$breed $seen", seen.containsAll(listOf(Doing.WALK, Doing.EAT, Doing.HAPPY)))
            assertFalse(scene.foodOut)
        }
    }

    @Test
    fun `it goes to bed and gets up, and fetches the ball`() {
        with(Play()) {
            run(15_000, asleep = true)
            assertEquals(Doing.SLEEP, scene.doing)
            run(200)
            assertEquals(Doing.SIT, scene.doing)
            scene.play(now)
            run(2_500)
            assertEquals(Doing.HAPPY, scene.doing)
            run(2_000)
            assertNull(scene.ballX)
        }
    }

    @Test
    fun `left alone it finds things to do, and can be called from any of them`() {
        for (breed in listOf(Breed.GOLDEN, Breed.TUXEDO)) with(Play(breed)) {
            val seen = mutableSetOf<Doing>()
            run(900_000) { seen += scene.doing }
            assertEquals(Doing.entries.toSet() - setOf(Doing.EAT, Doing.HAPPY, Doing.SLEEP) - (if (breed.cat) setOf(Doing.CHASE) else emptySet()), seen)
            run(60_000, asleep = true)
            assertEquals(Doing.SLEEP, scene.doing)
        }
    }

    @Test
    fun `it stays in its room`() {
        // At the bowl its picture, with nothing at its right edge, hangs over the side.
        with(Play()) { run(600_000) { assertTrue("${scene.x}", scene.x in 0f..BOWL_X.toFloat() - 5 - Breed.GOLDEN.eatX) } }
    }

    @Test
    fun `every picture fits, with its line round it`() {
        for (b in Breed.entries) for (pose in Pose.entries) for (step in 0..1) for (wag in 0..1) for (hat in Hat.entries) {
            val p = drawn(b, pose, step = step, wag = wag, hat = hat)
            val edge = (0 until p.h).flatMap { listOf(p.at[it * p.w], p.at[it * p.w + p.w - 1]) } + (0 until p.w).map { p.at[it] }
            // Only the line may touch the edge; anything else there has been cut off.
            assertTrue("$b $pose", edge.all { it == 0 || it == b.ink.toInt() || it == 0xFF4A2A40.toInt() })
        }
    }
}
