package com.homedeck.glucose

/** LibreLinkUp TrendArrow 1..5 (the provider's trend, never inferred). */
enum class Trend(val arrow: Int) {
    FALLING_QUICKLY(1),
    FALLING(2),
    STABLE(3),
    RISING(4),
    RISING_QUICKLY(5);

    companion object {
        fun fromArrow(arrow: Int?): Trend? = entries.firstOrNull { it.arrow == arrow }
    }
}

/** Where a reading came from. Demo rows are stored apart from real history and never mixed with it. */
enum class ReadingSource { LIBRE_LINK_UP, DEMO }

/**
 * timestampMillis is the sensor measurement time (UTC epoch millis).
 * connectionId is the LibreLinkUp patientId; receivedAt is when this app stored the reading.
 */
data class GlucoseReading(
    val timestampMillis: Long,
    val mgdl: Double,
    val trend: Trend?,
    val connectionId: String? = null,
    val receivedAt: Long? = null,
    val source: ReadingSource = ReadingSource.LIBRE_LINK_UP,
)
