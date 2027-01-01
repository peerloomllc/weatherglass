package com.peerloom.weatherglass

import com.peerloom.weatherglass.data.Condition
import java.time.LocalDate
import com.peerloom.weatherglass.data.Alert
import com.peerloom.weatherglass.data.MapWeather
import com.peerloom.weatherglass.data.Nws
import com.peerloom.weatherglass.data.activeAlerts
import com.peerloom.weatherglass.data.ageLabel
import com.peerloom.weatherglass.data.nowWeather
import com.peerloom.weatherglass.data.oldAge
import com.peerloom.weatherglass.data.todayOf
import com.peerloom.weatherglass.data.AlertKind
import com.peerloom.weatherglass.data.alertKind
import com.peerloom.weatherglass.data.OpenMeteo
import com.peerloom.weatherglass.data.Place
import com.peerloom.weatherglass.data.Quarter
import com.peerloom.weatherglass.data.TempUnit
import com.peerloom.weatherglass.data.WindUnit
import com.peerloom.weatherglass.data.compass
import com.peerloom.weatherglass.data.conditionFor
import com.peerloom.weatherglass.data.conditionLabel
import com.peerloom.weatherglass.data.hourLabel
import com.peerloom.weatherglass.data.rainTiming
import com.peerloom.weatherglass.data.seenAfter
import com.peerloom.weatherglass.data.temp
import com.peerloom.weatherglass.data.unseen
import com.peerloom.weatherglass.data.windText
import com.peerloom.weatherglass.data.Current
import com.peerloom.weatherglass.data.Forecast
import com.peerloom.weatherglass.data.Hour
import com.peerloom.weatherglass.data.Day
import com.peerloom.weatherglass.data.freezeTonight
import com.peerloom.weatherglass.data.rainSoon
import com.peerloom.weatherglass.data.donationDue
import com.peerloom.weatherglass.data.Settings
import com.peerloom.weatherglass.data.cityClockPatterns
import com.peerloom.weatherglass.data.rainToday
import com.peerloom.weatherglass.data.rainText
import com.peerloom.weatherglass.skin.Skins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.util.Locale

class WeatherTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun weatherCodes() {
        assertEquals(Condition.CLEAR, conditionFor(0))
        assertEquals(Condition.PARTLY_CLOUDY, conditionFor(2))
        assertEquals(Condition.FOG, conditionFor(48))
        assertEquals(Condition.RAIN, conditionFor(81))
        assertEquals(Condition.SLEET, conditionFor(66))
        assertEquals(Condition.SNOW, conditionFor(86))
        assertEquals(Condition.THUNDER, conditionFor(99))
        assertEquals("Clear", conditionLabel(0, false))
        assertEquals("Sunny", conditionLabel(0, true))
    }

    @Test fun units() {
        assertEquals(32, temp(0.0, TempUnit.F))
        assertEquals(72, temp(22.2, TempUnit.F))
        assertEquals(-4, temp(-4.4, TempUnit.C))
        assertEquals("10 mph", windText(16.1, WindUnit.MPH))
        assertEquals("5 m/s", windText(18.0, WindUnit.MS))
        assertEquals("N", compass(350))
        assertEquals("SW", compass(225))
        assertEquals("3pm", hourLabel("2026-11-25T15:00", false))
        assertEquals("12am", hourLabel("2026-11-25T00:00", false))
        assertEquals("15:00", hourLabel("2026-11-25T15:00", true))
    }

    private fun q(vararg mm: Double) = mm.mapIndexed { i, v ->
        Quarter(LocalDateTime.of(2026, 11, 25, 12, 0).plusMinutes(15L * i).toString(), v)
    }

    @Test fun alertKinds() {
        mapOf(
            "Tornado Warning" to AlertKind.TORNADO, "Tornado Watch" to AlertKind.TORNADO,
            "Hurricane Warning" to AlertKind.TROPICAL, "Tropical Storm Watch" to AlertKind.TROPICAL,
            "Storm Surge Warning" to AlertKind.TROPICAL, "Extreme Wind Warning" to AlertKind.TROPICAL,
            "Severe Thunderstorm Warning" to AlertKind.THUNDER,
            "Flash Flood Warning" to AlertKind.FLOOD, "Coastal Flood Advisory" to AlertKind.FLOOD,
            "Winter Storm Warning" to AlertKind.WINTER, "Freeze Warning" to AlertKind.WINTER,
            "Wind Chill Advisory" to AlertKind.WINTER, "Extreme Cold Warning" to AlertKind.WINTER,
            "Excessive Heat Warning" to AlertKind.HEAT,
            "High Wind Warning" to AlertKind.WIND_FIRE, "Red Flag Warning" to AlertKind.WIND_FIRE,
            "Dense Fog Advisory" to AlertKind.OTHER, "Air Quality Alert" to AlertKind.OTHER,
        ).forEach { (event, kind) -> assertEquals(event, kind, alertKind(event)) }
    }

    @Test fun rainTimingLine() {
        val now = LocalDateTime.of(2026, 11, 25, 12, 5)
        assertEquals("Rain starting in about 25 minutes", rainTiming(q(0.0, 0.0, 0.4, 0.6), now))
        assertEquals("Rain stopping in about 10 minutes", rainTiming(q(0.5, 0.0, 0.0), now))
        assertEquals("Snow starting in about 25 minutes", rainTiming(q(0.0, 0.0, 0.4), now, snow = true))
        assertNull(rainTiming(q(0.0, 0.0, 0.0, 0.0), now))
        assertNull(rainTiming(q(0.3, 0.3, 0.3), now))
        assertNull(rainTiming(emptyList(), now))
    }

    @Test fun parsesForecast() {
        val f = OpenMeteo.parseForecast(res("forecast.json"), Place("Berlin", 52.52, 13.41), nowMillis = 1L)
        assertEquals(3600, f.utcOffsetSeconds)
        assertEquals(48, f.hours.size)
        assertEquals(10, f.days.size)
        assertEquals(12, f.quarters.size)
        assertTrue(f.days.all { it.maxC >= it.minC })
        assertTrue(f.current.humidity in 0..100)
        assertEquals(7.5, f.days[0].sunHours, 0.001) // 27000 seconds
        assertEquals(0.0, f.days[1].sunHours, 0.001)
        assertNull(f.days[0].rainMm) // an answer without the daily total
        val withRain = res("forecast.json").replace("\"uv_index_max\":[", "\"precipitation_sum\":[20.3,null],\"uv_index_max\":[")
        val days = OpenMeteo.parseForecast(withRain, Place("Berlin", 52.52, 13.41)).days
        assertEquals(20.3, days[0].rainMm!!, 0.001)
        assertNull(days[1].rainMm)
        assertTrue(OpenMeteo.forecastUrl(1.0, 2.0).contains("precipitation_sum"))
    }

    @Test fun sunHoursRoundToHalfHours() {
        assertEquals("7.5h", com.peerloom.weatherglass.ui.sunHoursShort(7.4))
        assertEquals("8h", com.peerloom.weatherglass.ui.sunHoursShort(7.9))
        assertEquals("10 h 38 min", com.peerloom.weatherglass.ui.hoursMinutes(10.0 + 38 / 60.0))
    }

    @Test fun parsesSearch() {
        val r = OpenMeteo.parseSearch(res("search.json"))
        assertEquals("Denver", r.first().name)
        assertTrue(r.first().region.contains("United States"))
        assertTrue(OpenMeteo.parseSearch("""{"generationtime_ms":0.1}""").isEmpty())
    }

    @Test fun parsesAlerts() {
        val a = Nws.parse(res("alerts.json"))
        assertTrue(a.isNotEmpty())
        assertTrue(a.all { it.id.isNotEmpty() && it.event.isNotEmpty() })
        assertTrue(Nws.parse("""{"features":[]}""").isEmpty())
    }

    @Test fun alertsOnlyAskedForUsPlaces() {
        // "My location" has no country, so it goes by the map.
        fun here(lat: Double, lon: Double) = Nws.covers(Place("My location", lat, lon, isCurrent = true))
        mapOf(
            "Denver" to (39.74 to -104.98), "Seattle" to (47.61 to -122.33), "Detroit" to (42.33 to -83.05), "Buffalo" to (42.89 to -78.88),
            "Eastport" to (44.90 to -66.98), "Key West" to (24.56 to -81.78), "Brownsville" to (25.90 to -97.50), "El Paso" to (31.76 to -106.49),
            "San Diego" to (32.72 to -117.16), "Anchorage" to (61.2 to -149.9), "Juneau" to (58.30 to -134.42), "Attu" to (52.9 to 172.9),
            "Honolulu" to (21.3 to -157.9), "San Juan" to (18.47 to -66.1), "Guam" to (13.48 to 144.75), "Saipan" to (15.21 to 145.75),
            "Pago Pago" to (-14.28 to -170.70),
        ).forEach { (name, p) -> assertTrue(name, here(p.first, p.second)) }
        mapOf(
            "Toronto" to (43.65 to -79.38), "Montreal" to (45.50 to -73.57), "Vancouver" to (49.28 to -123.12), "Winnipeg" to (49.90 to -97.14),
            "Mexico City" to (19.43 to -99.13), "Monterrey" to (25.69 to -100.32), "Havana" to (23.13 to -82.38), "Nassau" to (25.06 to -77.35),
            "Santo Domingo" to (18.47 to -69.89), "Apia" to (-13.83 to -171.77), "Paris" to (48.86 to 2.35), "Sydney" to (-33.9 to 151.2),
        ).forEach { (name, p) -> assertFalse(name, here(p.first, p.second)) }
        // A searched city goes by its country, also right at the border.
        assertFalse(Nws.covers(Place("Windsor", 42.30, -83.02, "Ontario, Canada")))
        assertTrue(Nws.covers(Place("Detroit", 42.33, -83.05, "Michigan, United States")))
        assertFalse(Nws.covers(Place("Tbilisi", 41.69, 44.83, "Tbilisi, Georgia")))
        assertTrue(Nws.covers(Place("San Juan", 18.47, -66.11, "San Juan"))) // the search gives no country here
    }

    private fun alert(id: String, number: String? = null, severity: String = "Severe") = Alert(id, "Flood Warning", "", severity, number = number)

    @Test fun updatesKeepTheNumberOfTheWarning() {
        fun body(id: String, vtec: String) = """{"features":[{"properties":{"id":"$id","event":"Flood Warning","parameters":{$vtec}}}]}"""
        val first = Nws.parse(body("a", "\"VTEC\":[\"/O.NEW.KJAX.FL.W.0028.261228T0600Z-261229T0600Z/\"]")).single()
        val update = Nws.parse(body("b", "\"VTEC\":[\"/O.EXT.KJAX.FL.W.0028.000000T0000Z-261231T0600Z/\"]")).single()
        assertEquals("KJAX.FL.W.0028", first.key)
        assertEquals(first.key, update.key)
        assertEquals("c", Nws.parse(body("c", "")).single().key) // statements have no number
        assertTrue(Nws.parse(res("alerts.json")).all { it.number != null })
    }

    @Test fun aWarningIsNewOncePerPlace() {
        val home = Place("My location", 36.15, -95.99, isCurrent = true)
        val miami = Place("Miami", 25.77, -80.19, "Florida, United States")
        val places = listOf(home, miami)
        var seen = seenAfter(emptySet(), places, home, listOf(alert("a", "W1")))
        assertTrue(unseen(seen, home, listOf(alert("b", "W1"))).isEmpty()) // an update of the same warning
        assertTrue(unseen(seen, home.copy(lat = 36.7), listOf(alert("b", "W1"))).isEmpty()) // still "My location" after moving
        assertEquals(1, unseen(seen, miami, listOf(alert("b", "W1"))).size) // new for the other place
        assertEquals(1, unseen(seen, home, listOf(alert("c", "W2"))).size)
        // Checking one place leaves the other's alone.
        seen = seenAfter(seen, places, miami, emptyList())
        assertTrue(unseen(seen, home, listOf(alert("b", "W1"))).isEmpty())
        // More severe than before is news, less severe is not.
        assertEquals(1, unseen(seen, home, listOf(alert("d", "W1", "Extreme"))).size)
        assertTrue(unseen(seen, home, listOf(alert("d", "W1", "Minor"))).isEmpty())
        // Ended warnings, removed places and ids from older versions are forgotten.
        assertTrue(seenAfter(seen + "urn:oid:1", places, home, emptyList()).isEmpty())
        assertTrue(seenAfter(seen, listOf(miami), miami, emptyList()).isEmpty())
    }

    @Test
    fun everySkinIsInExactlyOneGroup() {
        val grouped = Skins.groups.flatMap { it.second }
        assertEquals(Skins.all.size, grouped.size)
        assertEquals(Skins.all.map { it.id }.toSet(), grouped.map { it.id }.toSet())
    }

    private fun forecast(hours: List<Pair<String, Double>>, quarters: List<Pair<String, Double>> = emptyList()) = Forecast(
        place = Place("Testville", 0.0, 0.0), fetchedAt = 0, utcOffsetSeconds = 0,
        current = Current("2026-11-25T18:00", 5.0, 5.0, 50, 5.0, 0, 3, false),
        hours = hours.map { (t, c) -> Hour(t, c, 0, 0.0, 3, false) },
        days = emptyList(),
        quarters = quarters.map { (t, mm) -> Quarter(t, mm) },
    )

    @Test
    fun freezeFiresInTheEveningOncePerNight() {
        val f = forecast(listOf("2026-11-25T18:00" to 4.0, "2026-11-26T03:00" to -1.5, "2026-11-26T05:00" to -2.0, "2026-11-26T12:00" to -9.0))
        val evening = LocalDateTime.parse("2026-11-25T18:20")
        val fr = freezeTonight(f, evening, 0.0, null)!!
        assertEquals(-2.0, fr.lowC, 0.01) // the noon -9 is after 10 am, so not "tonight"
        assertEquals(5, fr.at.hour)
        assertNull(freezeTonight(f, evening, 0.0, "2026-11-25")) // already sent today
        assertNull(freezeTonight(f, LocalDateTime.parse("2026-11-25T11:00"), 0.0, null)) // not evening
        assertNull(freezeTonight(f, evening, -5.0, null)) // not cold enough
    }

    @Test
    fun rainSoonOnlyWhenDryAndStartingWithinTheHour() {
        val now = LocalDateTime.parse("2026-11-25T14:00")
        val ms = 10_000_000_000L
        val q = listOf("2026-11-25T14:00" to 0.0, "2026-11-25T14:15" to 0.0, "2026-11-25T14:30" to 0.4, "2026-11-25T14:45" to 0.8)
        val f = forecast(listOf("2026-11-25T14:00" to 10.0), q)
        assertEquals(30L, rainSoon(f, now, ms, 0L)!!.minutes)
        assertNull(rainSoon(f, now, ms, ms - 30 * 60_000L)) // sent half an hour ago
        assertNull(rainSoon(f, LocalDateTime.parse("2026-11-25T23:00"), ms, 0L)) // quiet hours
        val wet = forecast(emptyList(), listOf("2026-11-25T14:00" to 0.5, "2026-11-25T14:15" to 0.5))
        assertNull(rainSoon(wet, now, ms, 0L)) // already raining
        val later = forecast(emptyList(), listOf("2026-11-25T14:00" to 0.0, "2026-11-25T15:30" to 0.5))
        assertNull(rainSoon(later, now, ms, 0L)) // more than an hour away
    }

    @Test
    fun addressesAreTheSameInEveryLanguage() {
        val before = Locale.getDefault()
        try {
            for (tag in listOf("en-US", "de-DE", "fr-FR", "ar-EG", "fa-IR")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals(tag, "https://api.weather.gov/alerts/active?status=actual&point=40.7128,-74.0060", Nws.alertsUrl(40.7128, -74.006))
                assertTrue(tag, MapWeather.url(listOf(40.7128 to -74.006, 1.5 to 2.25)).contains("?latitude=40.713,1.500&longitude=-74.006,2.250&"))
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    // Saved at 18:00 place time (UTC-5): 5 degrees then, 2 at 23:00, -3 at 07:00 the next day.
    private val savedAt = java.time.Instant.parse("2026-11-25T23:00:00Z").toEpochMilli()
    private val saved = forecast(listOf("2026-11-25T18:00" to 5.0, "2026-11-25T23:00" to 2.0, "2026-11-26T07:00" to -3.0)).copy(
        fetchedAt = savedAt, utcOffsetSeconds = -18000,
        days = listOf(Day("2026-11-25", 3, 9.0, 1.0, 0, "", "", 0.0), Day("2026-11-26", 0, 12.0, -3.0, 0, "", "", 0.0)),
    )
    private fun after(hours: Int, minutes: Int = 0) = savedAt + (hours * 60 + minutes) * 60_000L

    @Test
    fun nowComesFromTheHourlyForecastOnceTheReadingIsOld() {
        val fresh = nowWeather(saved.copy(current = saved.current.copy(tempC = 5.4)), after(0, 59))!!
        assertEquals(5.4, fresh.tempC, 0.01)
        assertEquals(50, fresh.reading!!.humidity)
        val night = nowWeather(saved, after(5, 40))!! // 23:40
        assertEquals(2.0, night.tempC, 0.01)
        assertNull(night.reading) // no wind, humidity or feels like from hours ago
        assertEquals(-3.0, nowWeather(saved, after(13))!!.tempC, 0.01) // 07:00
        assertNull(nowWeather(saved, after(60))) // the hourly forecast has run out
    }

    @Test
    fun todayFollowsThePlacesDate() {
        assertEquals("2026-11-25", todayOf(saved, after(5, 59))!!.date)
        assertEquals("2026-11-26", todayOf(saved, after(6))!!.date) // midnight there
        assertNull(todayOf(saved, after(72)))
    }

    @Test
    fun rainTodayIsTheWholeDay() {
        // 20.3 mm fell in the afternoon, and the hours left hold none of it.
        val wet = saved.copy(days = listOf(saved.days[0].copy(rainMm = 20.3), saved.days[1].copy(rainMm = 1.5)))
        assertEquals("0.80 in", rainText(rainToday(wet, after(5, 30))!!, TempUnit.F)) // 23:30 there
        assertEquals("1.5 mm", rainText(rainToday(wet, after(6, 1))!!, TempUnit.C)) // past midnight there
        assertNull(rainToday(saved, after(1))) // saved by an older version
        assertNull(rainToday(wet, after(72)))
    }

    @Test
    fun theHourlyCheckRunsOnlyWhenSomethingUsesIt() {
        val off = Settings(TempUnit.F, WindUnit.MPH, use24h = false, skin = "mono", alerts = false)
        assertFalse(off.needsBackground(hasWidget = false))
        assertTrue(off.needsBackground(hasWidget = true))
        assertTrue(off.copy(alerts = true).needsBackground(false))
        assertTrue(off.copy(freezeAlert = true).needsBackground(false))
        assertTrue(off.copy(rainSoonAlert = true).needsBackground(false))
        assertTrue(off.copy(shareGadgetbridge = true).needsBackground(false))
        assertTrue(off.copy(shareApps = true).needsBackground(false))
    }

    @Test
    fun cityClockNamesTheCity() {
        val t = LocalDateTime.parse("2026-12-30T12:04")
        fun lines(city: String, use24h: Boolean) = cityClockPatterns(city, use24h).map { t.format(java.time.format.DateTimeFormatter.ofPattern(it, Locale.US)) }
        assertEquals(listOf("Wed 12:04 PM in Tokyo", "12:04 PM in Tokyo", "12:04 PM there"), lines("Tokyo", false))
        assertEquals("Wed 12:04 in L'Aquila", lines("L'Aquila", true).first())
    }

    @Test
    fun ageShowsAfterTwoHours() {
        assertNull(oldAge(saved, after(2)))
        assertEquals("2 hr ago", oldAge(saved, after(2, 1)))
        assertEquals("1 day ago", oldAge(saved, after(30)))
        assertEquals("3 days ago", oldAge(saved, after(80)))
        assertEquals("just now", ageLabel(savedAt, savedAt))
    }

    @Test
    fun endedWarningsAreHidden() {
        fun alert(id: String, ends: String?) = Alert(id, "Tornado Warning", "", "Extreme", ends)
        val now = java.time.Instant.parse("2026-11-25T23:00:00Z").toEpochMilli()
        val list = listOf(
            alert("ended", "2026-11-25T17:59:00-05:00"),
            alert("active", "2026-11-25T18:01:00-05:00"),
            alert("no end", null),
            alert("unreadable", "soon"),
        )
        assertEquals(listOf("active", "no end", "unreadable"), activeAlerts(list, now).map { it.id })
    }

    @Test
    fun myLocationNeedsAFix() {
        assertFalse(Place("My location", 0.0, 0.0, isCurrent = true).located)
        assertTrue(Place("My location", 52.5, 13.4, isCurrent = true).located)
        assertTrue(Place("Null Island", 0.0, 0.0).located)
    }

    @Test
    fun donationReminderOnceAfterTwoWeeks() {
        val day = 24 * 60 * 60 * 1000L
        assertFalse(donationDue(0L, false, 13 * day))
        assertTrue(donationDue(0L, false, 14 * day))
        assertFalse(donationDue(0L, true, 30 * day)) // already shown: never again
    }

    @Test
    fun dailySkinGoesThroughEverySkinWithoutRepeatsInARow() {
        val n = Skins.all.size
        val start = LocalDate.ofEpochDay(n * 600L) // the first day of a round
        val days = (0L until 10L * n).map { Skins.daily(start.plusDays(it)) }
        days.zipWithNext().forEach { (a, b) -> assertTrue(a.id != b.id) }
        // Each round of n days shows every skin once.
        days.chunked(n).forEach { round -> assertEquals(n, round.toSet().size) }
        assertEquals(Skins.daily(start), Skins.byId(Skins.DAILY, start))
        assertEquals(Skins.daily(start), Skins.daily(start)) // the same all day
    }

    @Test
    fun gadgetbridgeSpecUsesKelvinSecondsAndOwmCodes() {
        val f = Forecast(
            place = Place("Here", 1.0, 2.0),
            fetchedAt = 1_795_701_600_000L, // 2026-11-26T14:00Z
            utcOffsetSeconds = -18000,
            current = Current("2026-11-26T09:00", 20.0, 21.0, 70, 12.5, 90, 61, true),
            hours = listOf(
                Hour("2026-11-26T07:00", 19.0, 10, 0.0, 3, true), // more than an hour ago: dropped
                Hour("2026-11-26T10:00", 21.0, 40, 0.2, 61, true),
            ),
            days = listOf(
                Day("2026-11-26", 61, 25.0, 15.0, 60, "2026-11-26T06:52", "2026-11-26T17:30", 6.0),
                Day("2026-11-27", 0, 26.0, 16.0, 0, "2026-11-27T06:53", "2026-11-27T17:30", 7.0),
            ),
            quarters = emptyList(),
        )
        val g = com.peerloom.weatherglass.data.gadgetbridgeSpec(f, "Rain")
        assertEquals(1_795_701_600, g.timestamp)
        assertEquals(293, g.currentTemp)
        assertEquals(500, g.currentConditionCode)
        assertEquals(298, g.todayMaxTemp)
        assertEquals(1_795_693_920, g.sunRise) // 06:52 at UTC-5 is 11:52Z
        assertEquals(1, g.forecasts.size) // starts tomorrow
        assertEquals(800, g.forecasts[0].conditionCode)
        assertEquals(listOf(1_795_705_200), g.hourly.map { it.timestamp }) // 10:00 local = 15:00Z
    }

    @Test
    fun parsesMapGrid() {
        val g = com.peerloom.weatherglass.data.MapWeather.parse(res("map.json"), 52.52, 13.41, nowMillis = 1L)
        assertEquals(13, g.n)
        assertEquals(12, g.hours.size)
        assertEquals(3, g.days.size)
        assertTrue(g.rain.all { it.size == 169 })
        assertTrue(g.sun.all { it.size == 169 })
        assertTrue(g.sun.flatten().all { it in 0.0..24.0 }) // hours, not seconds
        // Row 0 is the north edge, column 0 the west edge.
        assertEquals(54.52, g.lat(0), 0.001)
        assertTrue(g.lon(0) < 13.41 && g.lon(12) > 13.41)
    }

    @Test
    fun readsBasemap() {
        val f = listOf(java.io.File("src/main/assets/basemap.bin"), java.io.File("app/src/main/assets/basemap.bin")).first { it.exists() }
        val b = com.peerloom.weatherglass.ui.Basemap.read(f.readBytes())
        assertTrue(b.coast.size > 1000)
        assertTrue(b.cities.size > 4000)
        assertTrue(b.cities.any { it.name == "Berlin" })
        assertTrue(b.cities.zipWithNext().all { (a, c) -> a.pop >= c.pop }) // biggest first
    }

    @Test
    fun widgetFitJoinedLeavesOutPartsThatOverflow() {
        val measure: (String) -> Float = { it.length * 7.5f }
        // Wide monospace letters: high/low fits, adding place overflows.
        assertEquals(
            "H 72°  L 55°",
            com.peerloom.weatherglass.widget.fitJoined(listOf("H 72°  L 55°", "Chicago"), 140f, measure = measure),
        )
        // Normal width: both fit together.
        assertEquals(
            "H 72°  L 55°  ·  Chicago",
            com.peerloom.weatherglass.widget.fitJoined(listOf("H 72°  L 55°", "Chicago"), 200f, measure = measure),
        )
        // Skips an oversized middle part while keeping a shorter later one.
        assertEquals(
            "3h ago  ·  Rome",
            com.peerloom.weatherglass.widget.fitJoined(listOf("3h ago", "H 102°  L 88°", "Rome"), 120f, measure = measure),
        )
        // Returns empty when nothing fits.
        assertEquals(
            "",
            com.peerloom.weatherglass.widget.fitJoined(listOf("San Francisco"), 60f, measure = measure),
        )
    }

    @Test
    fun mapViewportZoomsPansAndClamps() {
        val base = com.peerloom.weatherglass.data.MapViewport()
        assertFalse(base.isZoomed)
        assertEquals(0f, base.px(0.0, 400f), 0.01f)
        assertEquals(400f, base.px(1.0, 400f), 0.01f)

        // Pinching around (0.75, 0.25) keeps that point under the fingers.
        val zoomed = base.transform(2f, 0f, 0f, fx = 0.75f, fy = 0.25f)
        assertTrue(zoomed.isZoomed)
        assertEquals(2f, zoomed.scale, 0.001f)
        assertEquals(300f, zoomed.px(0.75, 400f), 0.01f)
        assertEquals(100f, zoomed.py(0.25, 400f), 0.01f)

        // Panning past the edge clamps so grid edges never leave the canvas.
        val panned = zoomed.transform(1f, 5f, -5f)
        assertTrue(panned.px(0.0, 400f) <= 0.01f)
        assertTrue(panned.py(1.0, 400f) >= 399.99f)

        // Zoom scale is clamped to 1..4, and double-tap toggles between 2.5x and 1x.
        assertEquals(4f, base.zoomBy(10f).scale, 0.001f)
        assertEquals(1f, base.zoomBy(0.2f).scale, 0.001f)
        val dt = base.doubleTap(0.5f, 0.5f)
        assertEquals(2.5f, dt.scale, 0.001f)
        assertEquals(1f, dt.doubleTap(0.5f, 0.5f).scale, 0.001f)

        // Region grid spans 5 degrees each way (1,100 km across) and stays within valid lat/lon.
        val pts = MapWeather.points(52.52, 13.41, span = com.peerloom.weatherglass.data.MapArea.REGION.span)
        assertEquals(169, pts.size)
        assertEquals(57.52, pts.first().first, 0.001)
        assertEquals(47.52, pts.last().first, 0.001)
        val polar = MapWeather.points(87.0, 178.0, span = com.peerloom.weatherglass.data.MapArea.REGION.span)
        assertTrue(polar.all { (lat, lon) -> lat in -89.0..89.0 && lon in -180.0..180.0 })
    }
}
