package com.homedeck.media

import com.homedeck.media.MusicWatch.Change
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingTest {
    @Test
    fun linesHaveTimes() {
        val lines = parseLyrics("[ar: Band]\n[00:12.50] First\n[01:02.345][00:30] Again\n[00:40.1]\nno time")
        assertEquals(listOf(Line(12_500, "First"), Line(30_000, "Again"), Line(40_100, ""), Line(62_345, "Again")), lines)
        assertEquals(-1, lines.at(12_499))
        assertEquals(0, lines.at(12_500))
        assertEquals(3, lines.at(999_999))
        assertTrue(parseLyrics("").isEmpty())
    }

    @Test
    fun aSongOfAnotherLengthIsTheSecondChoice() = MockWebServer().use { server ->
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setBody("""{"id":1,"syncedLyrics":"[00:01.00] Hi","plainLyrics":"Hi"}"""))
        server.enqueue(MockResponse().setBody("""{"syncedLyrics":null}"""))
        val lyrics = Lyrics(base = server.url("/"))
        runBlocking {
            assertEquals(listOf(Line(1_000, "Hi")), lyrics.find("Band - Topic", "A & B", 200_400))
            assertTrue(lyrics.find("Band", "Instrumental", null).isEmpty())
        }
        assertEquals("/api/get?artist_name=Band&track_name=A%20%26%20B&duration=200", server.takeRequest().path)
        assertEquals("/api/get?artist_name=Band&track_name=A%20%26%20B", server.takeRequest().path)
    }

    @Test
    fun onlyARealStartOpensThePage() {
        val watch = MusicWatch()
        assertEquals("already playing when HomeDeck opened", Change.None, watch.see(true, 0))
        assertEquals(Change.None, watch.see(false, 1_000))
        assertEquals("the gap between songs", Change.None, watch.see(true, 4_000))
        assertEquals(Change.None, watch.see(false, 10_000))
        assertEquals(Change.None, watch.see(false, 54_000))
        assertEquals(Change.Stopped, watch.see(false, 55_000))
        assertEquals("said once", Change.None, watch.see(false, 90_000))
        assertEquals(Change.Started, watch.see(true, 91_000))
    }

    @Test
    fun theAccentIsTheCoversStrongestColourAndReadable() {
        fun of(vararg c: Long) = IntArray(100) { c[it % c.size].toInt() }
        assertNull(accentOf(of(0xff202020, 0xfff0f0f0)))
        val red = accentOf(of(0xff200000, 0xffc01010, 0xff808080))!!
        assertTrue(red shr 16 and 0xff > 200 && (red and 0xff) < (red shr 16 and 0xff))
        val blue = accentOf(of(0xff1020a0))!!
        val light = .2126 * (blue shr 16 and 0xff) + .7152 * (blue shr 8 and 0xff) + .0722 * (blue and 0xff)
        assertTrue("$light", light > 130)
    }

    @Test
    fun timesReadAsOnAPlayer() {
        assertEquals("0:05", clock(5))
        assertEquals("1:01:01", clock(3_661))
    }
}
