package com.peerloom.weatherglass.data

import kotlinx.serialization.Serializable

// Everything is stored in metric (°C, km/h, mm) and converted for display,
// so changing units never needs a new download.

@Serializable
data class Place(
    val name: String,
    val lat: Double,
    val lon: Double,
    val region: String = "",
    // The "My location" entry. Its lat/lon is the last fix we got while the
    // app was open. Background refreshes reuse it and never ask for location.
    val isCurrent: Boolean = false,
) {
    /** False for "My location" until the phone has found where it is. */
    val located get() = !(isCurrent && lat == 0.0 && lon == 0.0)

    /** Stays the same for "My location" when it moves. */
    val key get() = if (isCurrent) "current" else "$lat,$lon"
}

@Serializable
data class Current(
    val time: String,
    val tempC: Double,
    val feelsC: Double,
    val humidity: Int,
    val windKmh: Double,
    val windDir: Int,
    val code: Int,
    val isDay: Boolean,
)

@Serializable
data class Hour(
    val time: String, // local ISO, e.g. 2026-11-25T14:00
    val tempC: Double,
    val rainChance: Int,
    val rainMm: Double,
    val code: Int,
    val isDay: Boolean,
)

@Serializable
data class Day(
    val date: String, // 2026-11-25
    val code: Int,
    val maxC: Double,
    val minC: Double,
    val rainChance: Int,
    val sunrise: String,
    val sunset: String,
    val uvMax: Double,
    /** Hours of sunshine expected (0 in forecasts saved before this was added). */
    val sunHours: Double = 0.0,
    /** Rain and melted snow for the whole day, midnight to midnight (null in forecasts saved before this was added). */
    val rainMm: Double? = null,
)

@Serializable
data class Quarter(val time: String, val rainMm: Double)

@Serializable
data class Alert(
    val id: String,
    val event: String,
    val headline: String,
    val severity: String,
    val ends: String? = null,
    val description: String = "",
    /** The weather service's number for the warning. Every update of it has a new [id] and the same number. */
    val number: String? = null,
) {
    val key get() = number ?: id
}

@Serializable
data class Forecast(
    val place: Place,
    val fetchedAt: Long, // epoch millis
    val utcOffsetSeconds: Int,
    val current: Current,
    val hours: List<Hour>,
    val days: List<Day>,
    val quarters: List<Quarter>,
    val alerts: List<Alert> = emptyList(),
    /** The last check for warnings failed, so [alerts] holds the ones from before. */
    val alertsFailed: Boolean = false,
)
