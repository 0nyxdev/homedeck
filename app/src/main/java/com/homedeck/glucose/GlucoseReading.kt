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

/** timestampMillis is the sensor measurement time (UTC epoch millis). */
data class GlucoseReading(
    val timestampMillis: Long,
    val mgdl: Double,
    val trend: Trend?,
)
