package com.homedeck.ui.clock

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

private val HASH = Regex("[0-9a-f]{1,64}")

/** The picture chosen in the companion for behind the clock. One file in [dir], named after its contents. */
class ClockWallpaper(private val dir: File) {
    private fun saved() = dir.listFiles { f -> f.name.startsWith("wallpaper-") && f.extension == "jpg" }.orEmpty()

    private val current = MutableStateFlow(saved().maxByOrNull { it.lastModified() })
    val file: StateFlow<File?> = current.asStateFlow()

    /** Fetches the picture called [hash] unless it is the one already here. */
    suspend fun update(hash: String, fetch: suspend () -> ByteArray?) {
        if (!HASH.matches(hash)) return // it names a file
        val wanted = File(dir, "wallpaper-$hash.jpg")
        if (current.value == wanted) return
        val picture = fetch() ?: return
        withContext(Dispatchers.IO) {
            val partial = File(dir, "wallpaper.part")
            partial.writeBytes(picture)
            if (!partial.renameTo(wanted)) return@withContext
            current.value = wanted
            saved().filter { it != wanted }.forEach { it.delete() }
        }
    }
}
