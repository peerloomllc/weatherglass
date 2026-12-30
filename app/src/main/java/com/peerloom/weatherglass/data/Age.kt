package com.peerloom.weatherglass.data

import java.time.OffsetDateTime

// A saved forecast stays on screen when a new one cannot be downloaded, so
// everything shown as "now" or "today" is picked by the clock.

private const val HOUR_MS = 60 * 60_000L

/** The weather right now. [reading] has wind, humidity and feels like, and is null once it is over an hour old. */
class NowWeather(val tempC: Double, val code: Int, val isDay: Boolean, val reading: Current?)

/** The measured weather while it is under an hour old, after that the hourly forecast for this hour. Null when that has run out. */
fun nowWeather(f: Forecast, nowMillis: Long = System.currentTimeMillis()): NowWeather? {
    val c = f.current
    if (nowMillis - f.fetchedAt < HOUR_MS) return NowWeather(c.tempC, c.code, c.isDay, c)
    val now = placeNow(f.utcOffsetSeconds, nowMillis)
    val h = f.hours.firstOrNull { val t = parseLocal(it.time); !t.isAfter(now) && t.plusHours(1).isAfter(now) } ?: return null
    return NowWeather(h.tempC, h.code, h.isDay, null)
}

/** The forecast for the place's date today, or null when it has run out. */
fun todayOf(f: Forecast, nowMillis: Long = System.currentTimeMillis()): Day? {
    val today = placeNow(f.utcOffsetSeconds, nowMillis).toLocalDate().toString()
    return f.days.firstOrNull { it.date == today }
}

/** Rain for the whole of today at the place, or null when the saved forecast has no total for it. */
fun rainToday(f: Forecast, nowMillis: Long = System.currentTimeMillis()): Double? = todayOf(f, nowMillis)?.rainMm

/** Warnings that have not ended. One without a readable end time stays. */
fun activeAlerts(alerts: List<Alert>, nowMillis: Long = System.currentTimeMillis()): List<Alert> = alerts.filter { a ->
    val end = a.ends?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
    end == null || end > nowMillis
}

fun ageLabel(fetchedAt: Long, nowMillis: Long = System.currentTimeMillis()): String {
    val mins = (nowMillis - fetchedAt) / 60_000
    val days = mins / (60 * 24)
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "$mins min ago"
        days < 1 -> "${mins / 60} hr ago"
        days == 1L -> "1 day ago"
        else -> "$days days ago"
    }
}

/** The age of a forecast over 2 hours old, null for a newer one. */
fun oldAge(f: Forecast, nowMillis: Long = System.currentTimeMillis()): String? =
    if (nowMillis - f.fetchedAt > 2 * HOUR_MS) ageLabel(f.fetchedAt, nowMillis) else null
