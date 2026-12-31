package com.homedeck.ui.clock

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClockWallpaperTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun keepsTheNewestPictureAndFetchesItOnce() = runBlocking {
        val wallpaper = ClockWallpaper(folder.root)
        assertNull(wallpaper.file.value)
        var fetched = 0
        wallpaper.update("aa") { fetched++; byteArrayOf(1) }
        wallpaper.update("aa") { fetched++; byteArrayOf(1) }
        wallpaper.update("bb") { fetched++; byteArrayOf(2) }
        wallpaper.update("cc") { null } // gone from the PC meanwhile
        assertEquals(2, fetched)
        assertEquals(listOf("wallpaper-bb.jpg"), folder.root.list()!!.toList())
        assertEquals("after a restart", 2, ClockWallpaper(folder.root).file.value!!.readBytes().single().toInt())
    }

    @Test
    fun oneFromAPhoneStaysUntilAnotherIsChosenOnThePc() = runBlocking {
        fun shown() = ClockWallpaper(folder.root).file.value!!.readBytes().single().toInt()
        val wallpaper = ClockWallpaper(folder.root)
        wallpaper.update("aa") { byteArrayOf(1) }
        wallpaper.set(byteArrayOf(5))
        wallpaper.update("aa") { byteArrayOf(1) }
        assertEquals(5, shown())
        wallpaper.set(byteArrayOf(6))
        ClockWallpaper(folder.root).update("aa") { byteArrayOf(1) }
        assertEquals(6, shown())
        wallpaper.update("bb") { byteArrayOf(2) }
        assertEquals(2, shown())
        assertEquals(1, folder.root.list()!!.size)
    }

    @Test
    fun aNameThatIsNotAHashIsIgnored() = runBlocking {
        ClockWallpaper(folder.root).update("../x") { byteArrayOf(1) }
        assertEquals(0, folder.root.list()!!.size)
    }
}
