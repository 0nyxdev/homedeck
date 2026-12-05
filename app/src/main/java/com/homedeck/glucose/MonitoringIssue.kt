package com.homedeck.glucose

enum class MonitoringIssue(val title: String, val detail: String) {
    OFFLINE("Glucose connection lost", "Reconnect this device to the internet."),
    REQUEST_FAILED("LibreLinkUp unavailable", "HomeDeck will keep trying to reconnect."),
    RATE_LIMITED("LibreLinkUp is limiting requests", "HomeDeck will retry when the service allows it."),
    AUTHENTICATION("LibreLinkUp needs attention", "Check the follower account and sign in again."),
    NO_SHARED_SOURCE("Glucose sharing unavailable", "Check the selected person and their sharing settings."),
    MONITOR_NOT_RUNNING("Glucose monitoring stopped", "Open HomeDeck settings and check the glucose connection."),
    MISSING_DATA("No recent glucose data", "Check the sensor, phone and glucose sharing."),
}

internal fun GlucoseState.monitoringIssue(
    nowMillis: Long,
    elapsedMillis: Long,
    offlineSince: Long?,
    monitoringStartedMillis: Long,
    staleMinutes: Int,
    startRefused: Boolean,
    credentialsUnavailable: Boolean,
): MonitoringIssue? {
    val signalLossDelay = minOf(staleMinutes, 2) * 60_000L
    val missing = isStale(nowMillis, staleMinutes.toLong()) &&
        (latest != null || nowMillis - monitoringStartedMillis >= staleMinutes * 60_000L)
    fun prolonged(start: Long?) = start != null && elapsedMillis - start >= signalLossDelay

    return when {
        demo -> MonitoringIssue.MISSING_DATA.takeIf { missing }
        credentialsUnavailable -> MonitoringIssue.AUTHENTICATION
        startRefused -> MonitoringIssue.MONITOR_NOT_RUNNING
        prolonged(offlineSince) || (offlineSince != null && missing) -> MonitoringIssue.OFFLINE
        failure == MonitoringIssue.AUTHENTICATION || failure == MonitoringIssue.NO_SHARED_SOURCE -> failure
        failure != null && (prolonged(failureSinceElapsedMillis) || missing) -> failure
        missing -> MonitoringIssue.MISSING_DATA
        else -> null
    }
}
