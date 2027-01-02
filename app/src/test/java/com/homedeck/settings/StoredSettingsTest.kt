package com.homedeck.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import com.homedeck.alarm.AlarmType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Walks every field of [Settings], so one that is added but not stored, or that the companion can't edit, fails here. */
class StoredSettingsTest {
    private val fields = Settings::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.onEach { it.isAccessible = true }

    /** The defaults with only [field] changed, to another value it allows. */
    private fun changed(field: Field): Settings = Settings().also { s ->
        val old = field.get(s)
        field.set(s, when {
            field.name == "alarmSounds" -> mapOf(AlarmType.LOW to "low.mp3")
            field.name == "backgroundPages" -> setOf("HOME", "PC")
            field.name == "pageOrder" -> "QUICK,CLOCK"
            field.name == "clockColorRgb" -> 0x123456
            old is Boolean -> !old
            old is Int -> if (old > 0) old - 1 else 1
            field.name == "birthdays" -> "Alex 14 Mar"
            field.name == "calendars" -> "https://calendar.test/a.ics"
            old is String -> "changed"
            else -> field.type.enumConstants!!.first { it != old }
        })
    }

    @Test
    fun everySettingIsStoredOnItsOwn() {
        for (field in fields.filter { it.name != "lluEmailPresent" }) {
            val s = changed(field)
            assertEquals(s, mutablePreferencesOf().apply { write(s) }.toSettings())
        }
        assertEquals(Settings(), mutablePreferencesOf().toSettings())
    }

    @Test
    fun theCompanionCanEditEverySettingButThese() {
        fun values(s: Settings) = remoteFields(s, emptyMap(), remoteSupport = true).associate { it.key to it.value }
        val notRemote = fields.filter { values(changed(it)) == values(Settings()) }.map { it.name }.toSet()
        // How far setup got, and whether a login was typed on the Show.
        assertEquals(setOf("onboardingComplete", "lluEmailPresent"), notRemote)
    }

    /** These are in the file on every device out there. Adding one is fine; a changed or missing one loses somebody's setting. */
    @Test
    fun storedNamesNeverChange() {
        val names = mutablePreferencesOf().apply { write(Settings(clockColorRgb = 0)) }.asMap().keys.map { it.name }.sorted()
        assertEquals(NAMES, names.joinToString(" "))
    }

    @Test
    fun whatWasSavedAsDoodlesIsNerdoChatNow() = runBlocking {
        val old = preferencesOf(
            booleanPreferencesKey("doodle_page") to true,
            booleanPreferencesKey("doodle_opens") to true,
            booleanPreferencesKey("nerdochat_opens") to true,
            booleanPreferencesKey("doodle_sounds") to false,
            stringPreferencesKey("doodle_colour") to "RED",
            stringPreferencesKey("page_order") to "PC,DOODLES,CLOCK",
        )
        assertTrue(doodlesToNerdoChat.shouldMigrate(old))
        val new = doodlesToNerdoChat.migrate(old)
        val s = Settings(nerdoChatPage = true, nerdoChatOpens = false, nerdoChatSounds = false, nerdoChatColour = NerdoChatColour.RED, pageOrder = "PC,NERDOCHAT,CLOCK")
        assertEquals(s, new.toSettings())
        assertFalse(doodlesToNerdoChat.shouldMigrate(new))
        val file = Json.parseToJsonElement("""{"doodlePage":true,"doodleOpens":false,"doodleSounds":false,"doodleColour":"RED","pageOrder":"PC,DOODLES,CLOCK"}""").jsonObject
        assertEquals(s, importSettings(Settings(), file).getOrThrow())
    }

    @Test
    fun whatCannotBeUsedKeepsItsDefault() {
        val stored = mutablePreferencesOf(
            stringPreferencesKey("units") to "STONES",
            stringPreferencesKey("alarm_sound_low") to "../secret.mp3",
            intPreferencesKey("mute_hours") to 3,
            intPreferencesKey("alarm_volume_percent") to 900,
            intPreferencesKey("low_mgdl") to 9000,
        )
        // Alarm levels are checked together, where they are used.
        assertEquals(Settings(alarmVolumePercent = 100, lowMgDl = 9000), stored.toSettings())
    }

    private companion object {
        val NAMES = """
            alarm_brightness alarm_enabled alarm_from_hour alarm_high alarm_hours_limited alarm_no_data alarm_phone_bluetooth
            alarm_phone_check_seconds alarm_quiet_hours alarm_snooze_minutes alarm_sound_high alarm_sound_low alarm_sound_stale
            alarm_sound_urgent_low alarm_start_full alarm_to_hour alarm_volume_percent alarm_weekend_from_hour
            alarm_weekend_separate alarm_weekend_to_hour ambient_dim animations_enabled auto_return_minutes auto_update background_pages birthdays
            blank_during_quiet_hours calendars camera_cover_dims clock_24h clock_backdrop clock_bold clock_color_rgb clock_font clock_leading_zero
            clock_media_controls clock_page clock_seconds clock_show_glucose clock_style dark_lux dark_screen_off dark_screen_off_minutes
            day_brightness default_panel full_lux games_page glucose_enabled glucose_page ha_base_url ha_weather_entity
            high_mgdl history_retention_days home_entities home_groups home_page hysteresis_mgdl inactivity_dim_minutes kuma_url
            lit_room_overrides_night llu_patient_id low_mgdl music_bars music_lyrics music_opens music_page mute_hours mute_screen_control muted_brightness nerdochat_colour nerdochat_opens_page nerdochat_page nerdochat_sounds night_brightness
            night_end night_start night_style off_end off_hours off_start onboarding_complete page_order pc_page poll_interval_seconds presence_bright presence_hold_minutes quick_page quiet_days
            quiet_weekend quiet_weekend_end quiet_weekend_start remote_support screen_timeout_minutes seasonal_touches show_page_indicators
            stale_minutes theme_mode units urgent_low_mgdl volume_keys_pc wheel_page
        """.trimIndent().replace('\n', ' ')
    }
}
