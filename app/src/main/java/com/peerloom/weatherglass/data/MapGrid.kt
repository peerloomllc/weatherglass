package com.peerloom.weatherglass.data

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.Locale
import kotlin.math.cos

// The map screen's weather: rain for the next 12 hours and sunshine for the
// next 3 days on a square grid of points around a place, in one Open-Meteo
// request. Each point counts as one call against Open-Meteo's free limit of
// 10,000 a day, so the grid is only fetched when the map is opened and is
// kept for 30 minutes.

enum class MapArea(val label: String, val span: Double, val fileName: String) {
    LOCAL("Local", 2.0, "map_local.json"), // about 450 km across
    REGION("Region", 5.0, "map_region.json"), // about 1,100 km across
}

/** Zoom and pan state for the map, in fractions of the canvas width. */
data class MapViewport(val scale: Float = 1f, val panX: Float = 0f, val panY: Float = 0f) {
    val isZoomed get() = scale > 1.01f

    fun transform(factor: Float, dx: Float, dy: Float, fx: Float = 0.5f, fy: Float = 0.5f): MapViewport {
        val next = (scale * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val ratio = next / scale
        val maxPan = (next - 1f) / 2f
        val x = (panX * ratio + (fx - 0.5f) * (1f - ratio) + dx).coerceIn(-maxPan, maxPan)
        val y = (panY * ratio + (fy - 0.5f) * (1f - ratio) + dy).coerceIn(-maxPan, maxPan)
        return MapViewport(next, x, y)
    }

    fun zoomBy(factor: Float) = transform(factor, 0f, 0f, 0.5f, 0.5f)

    fun doubleTap(fx: Float, fy: Float) = if (scale > 1.05f) MapViewport() else transform(2.5f / scale, 0f, 0f, fx, fy)

    /** Maps a normalized grid coordinate [u] (0..1) into canvas pixels for canvas size [w]. */
    fun px(u: Double, w: Float): Float = ((u - 0.5) * scale + 0.5 + panX).toFloat() * w

    /** Maps a normalized grid coordinate [v] (0..1) into canvas pixels for canvas size [w]. */
    fun py(v: Double, w: Float): Float = ((v - 0.5) * scale + 0.5 + panY).toFloat() * w

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 4f
    }
}

@Serializable
data class MapGrid(
    val lat0: Double,
    val lon0: Double,
    /** Half the height of the area, in degrees of latitude. */
    val span: Double,
    val n: Int,
    val fetchedAt: Long,
    /** Local hour labels (ISO) for [rain], e.g. 2026-11-26T14:00. */
    val hours: List<String>,
    /** mm of rain per hour: rain[hour][point], points row by row from the north-west. */
    val rain: List<List<Double>>,
    val days: List<String>,
    /** Hours of sunshine: sun[day][point]. */
    val sun: List<List<Double>>,
) {
    fun lat(row: Int) = (lat0 + span - 2 * span * row / (n - 1)).coerceIn(-89.0, 89.0)
    fun lon(col: Int) = lon0 - lonSpan + 2 * lonSpan * col / (n - 1)
    /** Half the width of the area in degrees of longitude, so the area is square on the ground. */
    val lonSpan get() = span / cos(Math.toRadians(lat0)).coerceAtLeast(0.2)
}

object MapWeather {
    const val N = 13 // 169 points
    const val SPAN = 2.0 // about 450 km across
    private const val MAX_AGE_MS = 30 * 60_000L

    fun points(lat0: Double, lon0: Double, n: Int = N, span: Double = SPAN): List<Pair<Double, Double>> {
        val g = MapGrid(lat0, lon0, span, n, 0, emptyList(), emptyList(), emptyList(), emptyList())
        return (0 until n).flatMap { r -> (0 until n).map { c -> g.lat(r) to wrapLon(g.lon(c)) } }
    }

    private fun wrapLon(lon: Double): Double = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

    fun url(pts: List<Pair<Double, Double>>): String =
        "https://api.open-meteo.com/v1/forecast?latitude=" + pts.joinToString(",") { "%.3f".format(Locale.US, it.first) } +
            "&longitude=" + pts.joinToString(",") { "%.3f".format(Locale.US, it.second) } +
            "&hourly=precipitation&daily=sunshine_duration&forecast_hours=12&forecast_days=3&timezone=auto"

    fun parse(body: String, lat0: Double, lon0: Double, nowMillis: Long, n: Int = N, span: Double = SPAN): MapGrid {
        val r = json.decodeFromString(ListSerializer(Point.serializer()), body)
        val first = r.first()
        return MapGrid(
            lat0, lon0, span, n, nowMillis,
            hours = first.hourly.time,
            rain = first.hourly.time.indices.map { h -> r.map { it.hourly.rain.getOrNull(h) ?: 0.0 } },
            days = first.daily.time,
            sun = first.daily.time.indices.map { d -> r.map { (it.daily.sun.getOrNull(d) ?: 0.0) / 3600 } },
        )
    }

    /** The grid around a place: saved if under 30 minutes old, otherwise downloaded. */
    fun load(context: Context, place: Place, area: MapArea = MapArea.LOCAL, nowMillis: Long = System.currentTimeMillis()): MapGrid {
        val file = File(context.cacheDir, area.fileName)
        runCatching { json.decodeFromString(MapGrid.serializer(), file.readText()) }.getOrNull()?.let { g ->
            if (g.lat0 == place.lat && g.lon0 == place.lon && g.span == area.span && nowMillis - g.fetchedAt < MAX_AGE_MS) return g
        }
        val g = parse(httpGet(url(points(place.lat, place.lon, span = area.span))), place.lat, place.lon, nowMillis, span = area.span)
        runCatching { file.writeText(json.encodeToString(MapGrid.serializer(), g)) }
        return g
    }

    @Serializable
    private class Point(val hourly: Hourly, val daily: Daily)

    @Serializable
    private class Hourly(val time: List<String>, @SerialName("precipitation") val rain: List<Double?>)

    @Serializable
    private class Daily(val time: List<String>, @SerialName("sunshine_duration") val sun: List<Double?>)
}
