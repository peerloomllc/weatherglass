package com.peerloom.weatherglass.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Fetch, save and hand back. Alerts are fetched separately so a failed
// alerts call (or a place outside the US) never blocks the forecast.
class Repo(context: Context) {
    private val app = context.applicationContext
    val prefs = Prefs(context)
    val cache = Cache(context)

    suspend fun refresh(place: Place): Forecast = withContext(Dispatchers.IO) {
        val old = cache.load(place)
        val checked = if (prefs.settings.alerts) runCatching { Nws.fetch(place) } else Result.success(emptyList())
        // A failed check says nothing about the warnings we have, so keep them.
        val alerts = checked.getOrElse { activeAlerts(old?.alerts.orEmpty()) }
        val f = try {
            OpenMeteo.fetch(place)
        } catch (e: Exception) {
            // No forecast, but the warnings are checked apart from it.
            old?.let { cache.save(it.copy(alerts = alerts, alertsFailed = checked.isFailure)) }
            throw e
        }
        f.copy(alerts = alerts, alertsFailed = checked.isFailure).also {
            cache.save(it)
            if (place == prefs.selectedPlace()) Share.onNewForecast(app, it)
        }
    }

    /** Checks only the warnings, for places that are not on screen. Null when the check fails. */
    suspend fun alerts(place: Place): List<Alert>? = withContext(Dispatchers.IO) {
        runCatching { Nws.fetch(place) }.getOrNull()?.also { found ->
            cache.load(place)?.let { cache.save(it.copy(alerts = found, alertsFailed = false)) }
        }
    }

    // Skip the network when the saved forecast is younger than maxAgeMs.
    suspend fun refreshIfStale(place: Place, maxAgeMs: Long): Forecast? {
        val cached = cache.load(place)
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt < maxAgeMs) return cached
        return runCatching { refresh(place) }.getOrElse { cache.load(place) }
    }
}
