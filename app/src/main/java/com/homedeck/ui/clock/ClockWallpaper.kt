package com.homedeck.ui.clock

import com.homedeck.link.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

private val HASH = Regex("[0-9a-f]{1,64}")

/**
 * The picture for behind the clock, chosen in the companion or on a phone. One file in [dir]: "wallpaper-", the hash of
 * the companion's latest, and for one from a phone "-" and its own. So the companion's isn't fetched over the phone's
 * until another is chosen there.
 */
class ClockWallpaper(private val dir: File) {
    private fun saved() = dir.listFiles { f -> f.name.startsWith("wallpaper-") && f.extension == "jpg" }.orEmpty()

    private val current = MutableStateFlow(saved().maxByOrNull { it.lastModified() })
    val file: StateFlow<File?> = current.asStateFlow()

    /** Fetches the picture called [hash] unless it is the one already here. */
    suspend fun update(hash: String, fetch: suspend () -> ByteArray?) {
        if (!HASH.matches(hash)) return // it names a file
        if (offered() == hash) return
        save("wallpaper-$hash.jpg", fetch() ?: return)
    }

    /** Uses a picture from a phone. */
    suspend fun set(picture: ByteArray) = save("wallpaper-${offered()}-${sha256(picture).take(16)}.jpg", picture)

    private fun offered() = current.value?.nameWithoutExtension?.split('-')?.getOrNull(1) ?: "0"

    private suspend fun save(name: String, picture: ByteArray) = withContext(Dispatchers.IO) {
        val wanted = File(dir, name)
        val partial = File(dir, "wallpaper.part")
        partial.writeBytes(picture)
        if (!partial.renameTo(wanted)) return@withContext
        current.value = wanted
        saved().filter { it != wanted }.forEach { it.delete() }
    }
}
