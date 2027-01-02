package com.homedeck

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Which package may use which; `link` is the module shared with the phone app. The root package wires them together and may use them all. */
class BoundariesTest {
    private val uses = mapOf(
        "admin" to "",
        "agenda" to "",
        "alarm" to "glucose settings ui",
        "device" to "",
        "diagnostics" to "alarm glucose",
        "games" to "media ui wheel",
        "glucose" to "diagnostics",
        "home" to "settings ui",
        "media" to "alarm diagnostics home link settings ui",
        "nerdochat" to "media settings wheel",
        "pet" to "wheel",
        "remote" to "diagnostics link",
        "settings" to "admin agenda alarm diagnostics glucose home link update",
        "ui" to "glucose link settings",
        "update" to "alarm",
        "wheel" to "agenda media ui",
        "widget" to "",
    ).mapValues { it.value.split(' ').filter(String::isNotEmpty).toSet() }

    /** What Android starts by itself has to find the app or its screen from a bare Context. */
    private val usesTheApp = setOf("BootReceiver.kt", "PcPairReceiver.kt", "Updater.kt", "OpenHomeDeckWidget.kt")

    private val sources = File("src/main/java/com/homedeck")

    @Test
    fun packagesUseOnlyWhatTheyAreAllowedTo() {
        assertEquals(uses.keys, sources.listFiles()!!.filter { it.isDirectory }.map { it.name }.toSet())
        val wrong = uses.flatMap { (name, allowed) ->
            File(sources, name).walk().filter { it.extension == "kt" }.flatMap { file ->
                val text = file.readText()
                val packages = Regex("""com\.homedeck\.([a-z]+)\b""").findAll(text).map { it.groupValues[1] }.filter { it != name && it !in allowed }
                val root = Regex("""com\.homedeck\.(HomeDeckApp|MainActivity)\b""").findAll(text).map { it.groupValues[1] }.filter { file.name !in usesTheApp }
                (packages + root).distinct().map { "${file.name} uses $it" }
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** The rules for readings and alarms stay plain Kotlin, so every case can be tested here. */
    @Test
    fun glucoseAndAlarmRulesDoNotNeedAndroid() {
        val rules = listOf("alarm/AlarmEvaluator.kt", "alarm/AlarmFeed.kt", "glucose/Readings.kt", "glucose/GlucoseUnit.kt", "glucose/MonitoringIssue.kt", "settings/Schedules.kt")
        assertEquals(emptyList<String>(), rules.filter { Regex("""^import androidx?\.""", RegexOption.MULTILINE).containsMatchIn(File(sources, it).readText()) })
    }
}
