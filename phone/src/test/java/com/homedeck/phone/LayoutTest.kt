package com.homedeck.phone

import com.homedeck.link.RemoteField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LayoutTest {
    private fun field(key: String, section: String = "Display", value: String = "false") = RemoteField(key, section, key, "bool", value)

    /** Read from the Show's own list, so a setting added there needs a place here. */
    @Test fun everySettingOfTheShowHasOnePlace() {
        val source = File("../app/src/main/java/com/homedeck/settings/RemoteSettings.kt").readText()
        val theirs = Regex("""^    (?:Spec|bool|number|threshold|hour|background|choice<\w+>)\("(\w+)"[,)]""", RegexOption.MULTILINE).findAll(source).map { it.groupValues[1] }.toList() +
            Regex("""^    sound\(AlarmType\.(\w+)""", RegexOption.MULTILINE).findAll(source).map { "alarmSound" + it.groupValues[1] }
        val ours = SETTINGS_PAGES.flatMap { p -> p.groups.flatMap { it.second } }
        assertTrue(theirs.size > 60)
        assertEquals(theirs.sorted(), ours.sorted())
    }

    @Test fun glucoseOffLeavesOnlyItsSwitch() {
        val fields = listOf(field("glucoseEnabled", "Glucose"), field("lowMgDl", "Glucose"), field("alarmEnabled", "Alarms"), field("clock24h"), field("clockShowGlucose"), field("muteHours", "Alarms"))
        fun shown(all: List<RemoteField>) = SETTINGS_PAGES.flatMap { p -> placed(p, all).flatMap { it.second } }.map { it.key }.toSet()
        assertEquals(setOf("glucoseEnabled", "clock24h", "muteHours"), shown(fields))
        assertEquals(fields.map { it.key }.toSet(), shown(fields.map { it.copy(value = "true") }))
    }

    @Test fun percentagesAreSliders() {
        val brightness = RemoteField("dayBrightnessPercent", "Display", "Day brightness", "number", "80", unit = "%", min = 1, max = 100)
        assertTrue(slides(brightness))
        assertFalse("minutes are typed", slides(brightness.copy(unit = "min")))
        assertFalse(slides(brightness.copy(max = null)))
        assertFalse(slides(field("clock24h")))
    }

    @Test fun whatChangesAlarmsIsAskedAbout() {
        val off = field("glucoseEnabled", "Glucose")
        val low = field("lowMgDl", "Glucose")
        val mute = field("muteHours", "Alarms")
        assertTrue(needsConfirming(off, listOf(off)))
        assertFalse(needsConfirming(mute, listOf(off, mute)))
        val on = listOf(off.copy(value = "true"), low, mute)
        assertTrue(on.all { needsConfirming(it, on) })
        assertFalse(needsConfirming(field("clock24h"), on))
    }

    @Test fun unknownSettingsAreStillShown() {
        val fields = listOf(field("new", "Glucose", "true"), field("newer", "Something"), field("glucoseEnabled", "Glucose", "true"))
        assertEquals(listOf("More"), placed(SETTINGS_PAGES.first { it.name == "Connections" }, fields).map { it.first })
        assertEquals(listOf("Readings", "More"), placed(SETTINGS_PAGES.first { it.name == "Glucose" }, fields).map { it.first })
    }

    @Test fun pagesMoveAndHiddenOnesStay() {
        assertEquals("B,A,C", swapped("", listOf("A", "B", "C"), 0))
        assertEquals("C,HIDDEN,A", swapped("A,HIDDEN,C", listOf("A", "C"), 0))
        assertEquals(listOf("C", "A", "B"), inOrder("C,HIDDEN,A", listOf("A", "B", "C")))
        assertEquals(listOf("A", "B"), inOrder("", listOf("A", "B")))
    }

    @Test fun picturesCoverTheScreen() {
        for ((w, h) in listOf(30 to 90, 300 to 20, 4000 to 3000, 960 to 480, 961 to 481)) {
            val (fw, fh) = filling(w, h)
            assertTrue("$w x $h", fw >= 960 && fh >= 480 && (fw == 960 || fh == 480))
        }
    }
}
