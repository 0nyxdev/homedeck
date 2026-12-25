package com.homedeck.alarm

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream

/** Alarm sound setting for the tone HomeDeck generates itself ([AlarmTones]). */
const val BUILT_IN_SOUND = ""

private val soundExtensions = setOf("mp3", "ogg", "wav", "m4a", "flac")

/**
 * Sounds added on this device with [addAlarmSound]. Never shipped with the app: they may be someone else's
 * copyright. Internal storage, so they survive app updates and are there from boot.
 */
internal fun soundFolder(context: Context): File = File(context.filesDir, "alarm-sounds")

private const val MAX_SOUND_BYTES = 10 * 1024 * 1024L

/**
 * Copies a picked file in as an alarm sound and returns its name. Only one that decodes is kept, so a bad file is
 * refused here rather than found out by an alarm. Blocking: call off the main thread.
 */
fun addAlarmSound(context: Context, uri: Uri): Result<String> = runCatching {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
    requireNotNull(context.contentResolver.openInputStream(uri)) { "Can't read $name" }.use { saveAlarmSound(context, name, it) }
    name
}

internal fun saveAlarmSound(context: Context, name: String, from: InputStream) {
    require(name != BUILT_IN_SOUND && validSoundName(name) && name.substringAfterLast('.', "").lowercase() in soundExtensions) {
        "Use an mp3, ogg, wav, m4a or flac file"
    }
    val folder = soundFolder(context).apply { mkdirs() }
    val part = File(folder, ".adding")
    try {
        part.outputStream().use { to ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                total += n
                require(total <= MAX_SOUND_BYTES) { "$name is over 10 MB" }
                to.write(buffer, 0, n)
            }
        }
        require(playable(part)) { "$name isn't a sound this device can play" }
        check(part.renameTo(File(folder, name))) { "Can't save $name" }
    } finally {
        part.delete()
    }
}

private fun playable(file: File): Boolean {
    val player = MediaPlayer()
    return try {
        player.setDataSource(file.path)
        player.prepare()
        player.duration > 0
    } catch (_: Exception) {
        false
    } finally {
        player.release()
    }
}

/** File names that can be chosen as an alarm sound. Empty files are left out: they could only be silent. */
fun alarmSoundFiles(context: Context): List<String> = soundFolder(context).listFiles().orEmpty()
    .filter { it.isFile && it.length() > 0 && it.extension.lowercase() in soundExtensions }
    .map { it.name }.sortedBy { it.lowercase() }

/** The file for a chosen sound, or null when the built-in tone should play instead. */
internal fun alarmSoundFile(context: Context, name: String): File? =
    if (name == BUILT_IN_SOUND || !validSoundName(name)) null
    else soundFolder(context).resolve(name).takeIf { it.isFile && it.length() > 0 }

/** A bare file name: the companion can set this, so it must never reach outside the sound folder. */
fun validSoundName(name: String): Boolean =
    name == BUILT_IN_SOUND || (name.length <= 100 && name.none { it == '/' || it == '\\' || it.isISOControl() } && !name.startsWith("."))

/** "Libre low.mp3" -> "Libre low"; says so when the file has gone. */
fun soundLabel(name: String, available: List<String>): String = when (name) {
    BUILT_IN_SOUND -> "HomeDeck beep"
    in available -> name.substringBeforeLast('.')
    else -> "${name.substringBeforeLast('.')} (missing, beeps)"
}

/** Everything a picker offers: the beep, the files, and the current choice even if its file has gone. */
fun soundChoices(current: String, available: List<String>): List<String> = (listOf(BUILT_IN_SOUND) + available + current).distinct()
