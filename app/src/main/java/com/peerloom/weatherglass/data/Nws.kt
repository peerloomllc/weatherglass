package com.peerloom.weatherglass.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

// US National Weather Service active alerts. Free, no key, US only.

object Nws {
    fun alertsUrl(lat: Double, lon: Double) =
        "https://api.weather.gov/alerts/active?status=actual&point=" + String.format(Locale.US, "%.4f,%.4f", lat, lon)

    /**
     * Whether the place is in the US. Places outside it are never sent to the
     * NWS at all. A searched city goes by its country. "My location" has none,
     * and the search gives none for the US territories, so those go by the map.
     */
    fun covers(place: Place): Boolean {
        val country = place.region.substringAfterLast(", ", "")
        if (country.isNotEmpty()) return country == "United States"
        val (lat, lon) = place.lat to place.lon
        return inMainland(lat, lon) ||
            (lat in 51.0..72.0 && (lon <= -141.0 || lon >= 172.0)) || (lat in 54.6..60.5 && lon in -141.0..-129.9) || // Alaska
            (lat in 18.0..29.0 && lon in -179.0..-154.0) || // Hawaii
            (lat in 17.5..18.8 && lon in -68.1..-64.4) || // Puerto Rico and US Virgin Islands
            (lat in 13.0..21.0 && lon in 144.0..147.0) || // Guam and Northern Marianas
            (lat in -14.7..-11.0 && lon in -171.2..-168.0) // American Samoa
    }

    // The 48 states as "lat,lon" corners: close to the land borders, wide at sea.
    private val mainland = (
        "48.5,-125.2 48.5,-124.6 48.2,-123.7 48.3,-123.2 48.8,-123.3 49.05,-123.3 49.05,-95.2 49.45,-95.2 " +
        "49.4,-94.6 48.75,-94.5 48.6,-92.8 48.4,-92.0 48.1,-91.4 48.3,-90.8 48.05,-89.4 48.4,-88.6 47.0,-85.0 " +
        "46.55,-84.6 46.55,-84.1 46.2,-83.4 45.8,-83.3 45.3,-82.4 43.6,-82.1 43.0,-82.35 42.6,-82.45 " +
        "42.4,-82.85 42.3,-82.98 41.9,-83.0 41.6,-82.4 42.8,-78.95 43.1,-79.1 43.3,-79.1 43.6,-78.7 " +
        "43.6,-76.9 44.2,-76.5 45.05,-75.0 45.05,-71.55 45.35,-71.4 45.4,-70.95 45.6,-70.8 46.2,-70.4 " +
        "46.4,-70.1 46.7,-70.1 47.5,-69.3 47.4,-68.2 47.1,-67.7 45.75,-67.75 45.6,-67.4 44.8,-66.8 43.0,-68.0 " +
        "40.5,-69.0 35.0,-74.8 31.0,-79.6 27.0,-79.5 25.0,-79.8 24.0,-81.5 24.0,-83.5 25.8,-96.6 25.8,-97.6 " +
        "26.4,-99.2 27.5,-99.65 28.3,-100.4 29.7,-101.4 29.7,-102.5 28.9,-103.1 29.5,-104.5 31.7,-106.5 " +
        "31.7,-108.15 31.3,-108.15 31.3,-111.1 32.45,-114.8 32.5,-117.3 32.3,-118.5 33.5,-121.5 40.0,-125.5"
        ).split(" ").map { p -> p.split(",").let { it[0].toDouble() to it[1].toDouble() } }

    // Counts how often a line going east from the point crosses the outline.
    private fun inMainland(lat: Double, lon: Double): Boolean =
        mainland.indices.count { i ->
            val (aLat, aLon) = mainland[i]
            val (bLat, bLon) = mainland[(i + 1) % mainland.size]
            (aLat > lat) != (bLat > lat) && lon < aLon + (lat - aLat) / (bLat - aLat) * (bLon - aLon)
        } % 2 == 1

    /** Throws when the check fails. */
    fun fetch(place: Place): List<Alert> {
        if (!covers(place)) return emptyList()
        val body = try {
            httpGet(alertsUrl(place.lat, place.lon), accept = "application/geo+json")
        } catch (e: HttpException) {
            // Inside our outline but outside the US: the NWS answers 400 "out of bounds".
            if (e.code == 400) return emptyList()
            throw e
        }
        return parse(body)
    }

    fun parse(body: String): List<Alert> =
        json.decodeFromString(Resp.serializer(), body).features.map {
            val p = it.properties
            Alert(p.id, p.event, p.headline ?: p.event, p.severity ?: "Unknown", p.ends ?: p.expires, p.description ?: "", number(p.parameters.vtec))
        }.sortedBy { severityRank(it.severity) }

    // "/O.CON.KOUN.WS.W.0012.261229T1200Z-261230T0000Z/": the office, the kind of
    // warning and its count this year stay the same in every update.
    private fun number(vtec: List<String>) = vtec.firstOrNull()?.trim('/')?.split(".")?.takeIf { it.size > 5 }?.subList(2, 6)?.joinToString(".")

    internal fun severityRank(s: String) = when (s) {
        "Extreme" -> 0; "Severe" -> 1; "Moderate" -> 2; "Minor" -> 3; else -> 4
    }

    @Serializable private class Resp(val features: List<Feature> = emptyList())
    @Serializable private class Feature(val properties: Props)
    @Serializable private class Props(
        val id: String,
        val event: String,
        val headline: String? = null,
        val severity: String? = null,
        val ends: String? = null,
        val expires: String? = null,
        val description: String? = null,
        val parameters: Params = Params(),
    )
    @Serializable private class Params(@SerialName("VTEC") val vtec: List<String> = emptyList())
}

// The warnings already shown or sent, as "place|warning|severity". Kept per
// place, because the same warning can reach a second place later.

private fun seenKey(place: Place, a: Alert, rank: Int = Nws.severityRank(a.severity)) = "${place.key}|${a.key}|$rank"

/** The warnings not seen for [place] yet, or that have become more severe since. */
fun unseen(seen: Set<String>, place: Place, alerts: List<Alert>): List<Alert> =
    alerts.filter { a -> (0..Nws.severityRank(a.severity)).none { seenKey(place, a, it) in seen } }

/** [seen] after [alerts] came in for [place]. Forgets warnings that have ended and places not in [places]. */
fun seenAfter(seen: Set<String>, places: List<Place>, place: Place, alerts: List<Alert>): Set<String> =
    seen.filter { s -> places.any { it.key != place.key && s.startsWith("${it.key}|") } }.toSet() + alerts.map { seenKey(place, it) }

/** Groups of NWS alerts, each with its own notification switch. */
enum class AlertKind(val label: String) {
    TORNADO("Tornado"),
    TROPICAL("Hurricane & tropical"),
    THUNDER("Thunderstorm"),
    FLOOD("Flood"),
    WINTER("Winter & cold"),
    HEAT("Heat"),
    WIND_FIRE("Wind & fire"),
    OTHER("Other"),
}

/** Sorts an NWS event name such as "Tornado Warning" into its group. Order matters: "Wind Chill" is winter, not wind. */
fun alertKind(event: String): AlertKind {
    val e = event.lowercase()
    fun has(vararg w: String) = w.any { it in e }
    return when {
        has("tornado") -> AlertKind.TORNADO
        has("hurricane", "tropical", "typhoon", "storm surge", "extreme wind") -> AlertKind.TROPICAL
        has("thunderstorm") -> AlertKind.THUNDER
        has("flood", "hydrologic") -> AlertKind.FLOOD
        has("winter", "blizzard", "ice storm", "snow", "sleet", "freez", "frost", "cold", "wind chill") -> AlertKind.WINTER
        has("heat") -> AlertKind.HEAT
        has("wind", "fire", "red flag", "dust", "smoke") -> AlertKind.WIND_FIRE
        else -> AlertKind.OTHER
    }
}
