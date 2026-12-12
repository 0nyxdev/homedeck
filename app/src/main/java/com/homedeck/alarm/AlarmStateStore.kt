package com.homedeck.alarm

import androidx.core.content.edit
import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Persists acknowledgements, snoozes and the last reading so they survive process death.
 * One JSON string in SharedPreferences. Failures are swallowed: the alarm then starts fresh.
 */
object AlarmStateStore {

    data class Snapshot(val state: AlarmState, val reading: GlucoseReading?)

    @Serializable
    private data class Stored(
        val active: List<String> = emptyList(),
        val acknowledged: List<String> = emptyList(),
        val snoozedUntil: Map<String, Long> = emptyMap(),
        val readingMillis: Long? = null,
        val readingMgdl: Int? = null,
    )

    private const val PREFS = "alarm_state"
    private const val KEY = "snapshot"
    private val json = Json { ignoreUnknownKeys = true }

    internal fun encode(snapshot: Snapshot): String {
        val s = snapshot.state
        val r = snapshot.reading
        return json.encodeToString(
            Stored.serializer(),
            Stored(
                active = s.active.map { it.name },
                acknowledged = s.acknowledged.map { it.name },
                snoozedUntil = s.snoozedUntil.mapKeys { it.key.name },
                readingMillis = r?.timestampMillis,
                readingMgdl = r?.mgdl,
            ),
        )
    }

    internal fun decode(text: String): Snapshot {
        val s = json.decodeFromString(Stored.serializer(), text)
        fun types(names: List<String>) = names.mapNotNull { n -> AlarmType.entries.firstOrNull { it.name == n } }.toSet()
        val snoozes = s.snoozedUntil.mapNotNull { (k, v) ->
            AlarmType.entries.firstOrNull { it.name == k }?.let { it to v }
        }.toMap()
        val reading = if (s.readingMillis != null && s.readingMgdl != null) {
            GlucoseReading(s.readingMillis, s.readingMgdl)
        } else null
        return Snapshot(AlarmState(types(s.active), types(s.acknowledged), snoozes), reading)
    }

    fun load(context: Context): Snapshot? = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)?.let(::decode)
    }.getOrNull()

    fun save(context: Context, snapshot: Snapshot) {
        val _ = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, encode(snapshot)) }
        }
    }
}
