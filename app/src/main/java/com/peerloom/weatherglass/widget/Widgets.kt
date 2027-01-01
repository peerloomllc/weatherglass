package com.peerloom.weatherglass.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.peerloom.weatherglass.R
import com.peerloom.weatherglass.data.Cache
import com.peerloom.weatherglass.data.Forecast
import com.peerloom.weatherglass.data.Prefs
import com.peerloom.weatherglass.data.Settings
import com.peerloom.weatherglass.data.cityClockPatterns
import com.peerloom.weatherglass.data.conditionLabel
import com.peerloom.weatherglass.data.dayLabel
import com.peerloom.weatherglass.data.hourLabel
import com.peerloom.weatherglass.data.NowWeather
import com.peerloom.weatherglass.data.nowWeather
import com.peerloom.weatherglass.data.oldAge
import com.peerloom.weatherglass.data.parseLocal
import com.peerloom.weatherglass.data.placeNow
import com.peerloom.weatherglass.data.tempText
import com.peerloom.weatherglass.data.todayOf
import com.peerloom.weatherglass.skin.Font
import com.peerloom.weatherglass.skin.Palette
import com.peerloom.weatherglass.skin.Skin
import com.peerloom.weatherglass.skin.Skins
import com.peerloom.weatherglass.skin.iconFor
import com.peerloom.weatherglass.ui.MainActivity
import com.peerloom.weatherglass.work.RefreshWorker
import java.util.TimeZone

// Four widgets. Each shows a chosen set of parts (clock, date, place, high
// and low, rain chance, next hours, next days), picked on the widget's
// settings screen. Each kind has its own defaults. Parts that do not fit the
// widget's current size are left out, lowest first.
//
// Widgets read the saved forecast and never touch the network themselves.
// Tapping one opens the app.

enum class Part(val label: String) {
    CLOCK("Time"),
    DATE("Date"),
    PLACE("Place name"),
    HIGH_LOW("Today's high and low"),
    RAIN("Rain chance"),
    HOURS("Next hours"),
    DAYS("Next days"),
}

fun partKey(p: Part) = booleanPreferencesKey("part_${p.name}")

// A widget's content keeps running between updates, so it must not hold on
// to what it read at start. Each update bumps this number in the widget's
// own state, and the content reloads the saved forecast when it changes.
private val VERSION = longPreferencesKey("version")

object Widgets {
    val all: List<WeatherWidget> get() = listOf(SmallWidget(), MediumWidget(), LargeWidget(), ClockWidget())

    fun byReceiver(className: String?): WeatherWidget? = when (className) {
        SmallWidgetReceiver::class.java.name -> SmallWidget()
        MediumWidgetReceiver::class.java.name -> MediumWidget()
        LargeWidgetReceiver::class.java.name -> LargeWidget()
        ClockWidgetReceiver::class.java.name -> ClockWidget()
        else -> null
    }

    /** Whether a Weatherglass widget is on the home screen. */
    fun placed(context: Context): Boolean {
        val mgr = AppWidgetManager.getInstance(context)
        return mgr.getInstalledProvidersForPackage(context.packageName, null).any { mgr.getAppWidgetIds(it.provider).isNotEmpty() }
    }

    suspend fun updateAll(context: Context) {
        val mgr = GlanceAppWidgetManager(context)
        all.forEach { w ->
            runCatching { mgr.getGlanceIds(w.javaClass).forEach { id -> bump(context, w, id) } }
        }
    }

    suspend fun bump(context: Context, w: GlanceAppWidget, id: GlanceId) {
        updateAppWidgetState(context, id) { it[VERSION] = (it[VERSION] ?: 0L) + 1 }
        w.update(context, id)
    }
}

internal class WData(val forecast: Forecast?, val settings: Settings, val skin: Skin, val p: Palette) {
    val now = forecast?.let { nowWeather(it) }
    val today = forecast?.let { todayOf(it) }
    val age = forecast?.let { oldAge(it) }

    /** The city's zone when its time differs from the phone's. "My location" is where the phone is. */
    val cityZone = forecast?.takeIf {
        !it.place.isCurrent && it.utcOffsetSeconds != TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000
    }?.let { "GMT" + java.time.ZoneOffset.ofTotalSeconds(it.utcOffsetSeconds).id.replace("Z", "") }
}

private fun load(context: Context): WData {
    val prefs = Prefs(context)
    val s = prefs.settings
    val skin = Skins.byId(s.skin)
    val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val f = prefs.selectedPlace()?.let { Cache(context).load(it) }
    return WData(f, s, skin, skin.palette(dark))
}

abstract class WeatherWidget : GlanceAppWidget() {
    abstract val defaults: Set<Part>
    override val sizeMode: SizeMode = SizeMode.Exact

    fun parts(state: Preferences): Set<Part> =
        Part.entries.filter { state[partKey(it)] ?: (it in defaults) }.toSet()

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val state = currentState<Preferences>()
            val version = state[VERSION] ?: 0L
            val d = remember(version) { load(context) }
            Frame(d) { Body(context, d, parts(state)) }
        }
    }
}

class SmallWidget : WeatherWidget() { override val defaults = setOf(Part.PLACE) }
class MediumWidget : WeatherWidget() { override val defaults = setOf(Part.PLACE, Part.HIGH_LOW, Part.RAIN, Part.HOURS) }
class LargeWidget : WeatherWidget() { override val defaults = setOf(Part.PLACE, Part.HIGH_LOW, Part.RAIN, Part.HOURS, Part.DAYS) }
class ClockWidget : WeatherWidget() { override val defaults = setOf(Part.CLOCK, Part.DATE, Part.PLACE, Part.HIGH_LOW) }

/** The first widget of a kind starts the hourly check if it was off, and the last one stops it if nothing else needs it. */
abstract class WeatherWidgetReceiver(override val glanceAppWidget: GlanceAppWidget) : GlanceAppWidgetReceiver() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshWorker.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        RefreshWorker.schedule(context)
    }
}

class SmallWidgetReceiver : WeatherWidgetReceiver(SmallWidget())
class MediumWidgetReceiver : WeatherWidgetReceiver(MediumWidget())
class LargeWidgetReceiver : WeatherWidgetReceiver(LargeWidget())
class ClockWidgetReceiver : WeatherWidgetReceiver(ClockWidget())

/** Joins as many whole [items] with [sep] as fit within [maxWidth], leaving out any that would be cut off. */
internal fun fitJoined(items: List<String>, maxWidth: Float, sep: String = "  ·  ", measure: (String) -> Float): String {
    var line = ""
    for (item in items) {
        val next = if (line.isEmpty()) item else "$line$sep$item"
        if (measure(next) <= maxWidth) line = next
    }
    return line
}

/** Measures text as the widget draws it, at the phone's text size, to decide what fits. */
private class Fit(context: Context, skin: Skin) {
    private val screen = context.resources.displayMetrics
    private val baseTypeface = when (skin.font) { Font.SERIF -> Typeface.SERIF; Font.MONO -> Typeface.MONOSPACE; Font.SANS -> Typeface.SANS_SERIF }
    private val regular = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = baseTypeface }
    private val medium = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(baseTypeface, Typeface.BOLD) }
    private fun px(sp: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), screen)

    /** Text this large gets fewer parts, each on its own line. */
    val big = context.resources.configuration.fontScale >= 1.3f

    /** A height in dp that suits text of [sp], for the phone's text size. */
    fun grow(dp: Int, sp: Int) = dp * (px(sp) / screen.density / sp).coerceAtLeast(1f)

    fun width(text: String, sp: Int, bold: Boolean = false): Float {
        val p = if (bold) medium else regular
        p.textSize = px(sp)
        return p.measureText(text) / screen.density
    }

    /** The largest clock size, up to [most], with room for a line of [below] dp under it. Null when there is none. */
    fun clockSp(most: Int, below: Float, room: Float) = (most downTo 20 step 2).firstOrNull { grow(it + 8, it) + below <= room }

    // Rough heights in dp.
    val clock = grow(52, 44)
    val date = grow(20, 14)
    val city = grow(16, 12)
    val now = grow(50, 34)
    val line = grow(17, 12)
    val hours = 22 + grow(40, 12)
    val day = grow(25, 14)
}

/** The space around the content in dp, both sides together. */
private fun pad(size: DpSize) = if (size.width < 140.dp || size.height < 90.dp) 16 else 28

@Composable
private fun Body(context: Context, d: WData, parts: Set<Part>) {
    val size = LocalSize.current
    val f = d.forecast
    val fit = Fit(context, d.skin)
    val clock = Part.CLOCK in parts
    val city = clock && d.cityZone != null
    // Too short to stack the time over the weather: put it all on one line.
    if ((clock || Part.DATE in parts) && size.width >= 230.dp && size.height.value < pad(size) + fit.clock + fit.now) return Wide(context, d, f, parts, fit)
    if (size.height < 90.dp || size.width < 180.dp) return Compact(context, d, f, parts, fit)

    var room = size.height.value - pad(size)
    val width = size.width.value - pad(size)
    // The city's time takes the date's place when there is no room for both.
    val date = Part.DATE in parts && (!city || room >= fit.clock + fit.date + fit.city + fit.now)
    val showClock = (clock || date) && room >= fit.now + fit.clock
    if (showClock) room -= (if (clock) fit.clock else 0f) + (if (date) fit.date else 0f) + (if (city) fit.city else 0f)
    room -= fit.now
    val lines = if (fit.big && f != null) nowLines(d, f, parts).filter { fit.width(it, 12) <= width }.take((room / fit.line).toInt().coerceIn(0, 3)) else emptyList()
    room -= lines.size * fit.line
    val showHours = f != null && Part.HOURS in parts && room >= fit.hours
    if (showHours) room -= fit.hours + 8
    // Very large text or wide monospace letters leave no width for a day's name beside its temperatures.
    val dayFits = fit.width("Tomorrow", 14) + 2 * fit.width("-10°", 14, bold = true) + 42 <= width
    val dayRainFits = fit.width("Tomorrow", 14) + fit.width("100%  ", 11) + 2 * fit.width("-10°", 14, bold = true) + 42 <= width
    val dayCount = if (f != null && Part.DAYS in parts && dayFits) (room / fit.day).toInt().coerceIn(0, 6) else 0

    Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        if (showClock) {
            Clock(context, d, fit, clock, date, city, if (size.width < 200.dp) 36 else 44, cityWidth = width)
            Spacer(GlanceModifier.height(6.dp))
        }
        if (f == null || d.now == null) {
            Txt(d, if (f == null) "Open Weatherglass to set a place" else "Open Weatherglass to update", 13.sp, subtle = true)
            return@Column
        }
        if (fit.big) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(context, d, d.now.code, d.now.isDay, 44.dp)
                Spacer(GlanceModifier.width(10.dp))
                Txt(d, tempText(d.now.tempC, d.settings.tempUnit), 34.sp)
            }
            lines.forEach { Txt(d, it, 12.sp, subtle = true) }
        } else NowRow(context, d, f, d.now, parts, fit, width)
        if (showHours) {
            Spacer(GlanceModifier.height(8.dp))
            val most = if (size.width < 200.dp) 3 else 5
            val n = (width / (maxOf(fit.width("10pm", 11), fit.width("100°", 13, bold = true)) + 6)).toInt().coerceIn(1, most)
            HoursRow(context, d, f, n, Part.RAIN in parts)
        }
        if (dayCount > 0) {
            Spacer(GlanceModifier.height(6.dp))
            DaysRows(context, d, f, dayCount, Part.RAIN in parts && !fit.big && dayRainFits)
        }
    }
}

/** What stands beside the temperature, as separate lines for very large text. */
private fun nowLines(d: WData, f: Forecast, parts: Set<Part>) = listOfNotNull(
    d.age,
    f.place.name.takeIf { Part.PLACE in parts },
    d.today?.takeIf { Part.HIGH_LOW in parts }?.let { "H ${tempText(it.maxC, d.settings.tempUnit)}  L ${tempText(it.minC, d.settings.tempUnit)}" },
    d.today?.takeIf { Part.RAIN in parts && it.rainChance >= 20 }?.let { "Rain ${it.rainChance}%" },
)

// A short widget (about one row), three cells or more wide, with the time
// or date: everything on one line in three blocks, like a bedside clock. Time and date on the left,
// the weather symbol and its name in the middle, the temperature with
// today's high over low beside it (and the place under it) on the right.
@Composable
private fun Wide(context: Context, d: WData, f: Forecast?, parts: Set<Part>, fit: Fit) {
    val size = LocalSize.current
    val roomy = size.width >= 300.dp
    // The city's time is wider than the date: it gets almost half, and the
    // name of the weather makes way for it.
    val city = Part.CLOCK in parts && d.cityZone != null
    val date = Part.DATE in parts && !city
    val width = size.width.value - pad(size)
    val left = width * 0.46f
    val col = if (city) (width - left) / 2f else width / 3f
    val most = if (roomy) 34 else 28
    val sp = fit.clockSp(most, if (city) fit.city else if (date) fit.date else 0f, size.height.value - pad(size))
    Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Column(if (city) GlanceModifier.width(left.dp) else GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.Start) {
            Clock(context, d, fit, Part.CLOCK in parts, date && (sp != null || Part.CLOCK !in parts), city && sp != null, sp ?: most, ampm = !fit.big, cityWidth = left)
        }
        val c = d.now
        if (f == null || c == null) {
            Txt(d, "Open Weatherglass", 13.sp, subtle = true)
            return@Row
        }
        Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Big enough (40dp and up) to show skins' full pictures, like the die
            // in Tabletop dice, rather than their small plain symbols.
            Icon(context, d, c.code, c.isDay, if (roomy) 48.dp else 42.dp)
            val cond = label(d, conditionLabel(c.code, c.isDay))
            if (!city && !fit.big && fit.width(cond, 12) <= col - 2f) Txt(d, cond, 12.sp, subtle = true)
        }
        Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.End) {
            val today = d.today
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(d, tempText(c.tempC, d.settings.tempUnit), if (roomy) 32.sp else 26.sp)
                if (today != null && Part.HIGH_LOW in parts && !fit.big) {
                    Spacer(GlanceModifier.width(4.dp))
                    Column {
                        Txt(d, tempText(today.maxC, d.settings.tempUnit), 12.sp)
                        Txt(d, tempText(today.minC, d.settings.tempUnit), 12.sp, subtle = true)
                    }
                }
            }
            val sub = if (fit.big) "" else fitJoined(
                listOfNotNull(d.age, f.place.name.takeIf { Part.PLACE in parts }),
                col - 2f,
            ) { fit.width(it, 12) }
            if (sub.isNotEmpty()) Txt(d, sub, 12.sp, subtle = true)
        }
    }
}

// Short widgets: optional clock, then icon and temperature, with the place
// and high/low beside them, or under them when the widget is narrow.
@Composable
private fun Compact(context: Context, d: WData, f: Forecast?, parts: Set<Part>, fit: Fit) {
    val size = LocalSize.current
    val narrow = size.width < 140.dp
    val clock = Part.CLOCK in parts || Part.DATE in parts
    val city = Part.CLOCK in parts && d.cityZone != null
    val date = Part.DATE in parts && !city
    val width = size.width.value - pad(size)
    val room = size.height.value - pad(size)
    val subSp = if (narrow) 11 else 12
    val clockSpace = if (clock) fit.width(if (d.settings.use24h) "00:00" else "10:00", 30) + 12 else 0f
    val subWidth = (width - clockSpace - (if (narrow) 0 else 44) - 2f).coerceAtLeast(0f)
    val subFitsHeight = !fit.big || (!clock && fit.grow(34, 26) + fit.line <= room)
    val sub = if (f != null && subFitsHeight) {
        fitJoined(listOfNotNull(
            d.age,
            d.today?.takeIf { Part.HIGH_LOW in parts }?.let { t -> "${tempText(t.maxC, d.settings.tempUnit)} / ${tempText(t.minC, d.settings.tempUnit)}" },
            f.place.name.takeIf { Part.PLACE in parts },
        ), subWidth) { fit.width(it, subSp) }
    } else ""
    Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        if (clock) {
            val sp = fit.clockSp(30, if (city) fit.city else if (date) fit.date else 0f, room)
            Clock(context, d, fit, Part.CLOCK in parts, date && (sp != null || Part.CLOCK !in parts), city && sp != null, sp ?: 30, cityWidth = size.width.value - 100)
            Spacer(GlanceModifier.width(12.dp))
        }
        val c = d.now
        if (f == null || c == null) {
            Txt(d, "Open Weatherglass", 13.sp, subtle = true)
            return@Row
        }
        Column(GlanceModifier.defaultWeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(context, d, c.code, c.isDay, if (narrow) 26.dp else 36.dp)
                Spacer(GlanceModifier.width(if (narrow) 4.dp else 8.dp))
                Column {
                    Txt(d, tempText(c.tempC, d.settings.tempUnit), if (narrow) 22.sp else 26.sp)
                    if (!narrow && sub.isNotEmpty()) Txt(d, sub, 12.sp, subtle = true)
                }
            }
            if (narrow && sub.isNotEmpty()) Txt(d, sub, 11.sp, subtle = true)
        }
    }
}

@Composable
private fun Frame(d: WData, content: @Composable () -> Unit) {
    Box(
        GlanceModifier.fillMaxSize().background(Color(d.p.bgTop)).cornerRadius(d.skin.corner.coerceAtLeast(4).dp)
            .padding((pad(LocalSize.current) / 2).dp).clickable(actionStartActivity<MainActivity>()),
        contentAlignment = Alignment.CenterStart,
    ) { content() }
}

@Composable
private fun Clock(context: Context, d: WData, fit: Fit, time: Boolean, date: Boolean, city: Boolean, timeSp: Int, ampm: Boolean = false, cityWidth: Float) {
    val layout = when (d.skin.font) {
        Font.SERIF -> R.layout.widget_clock_serif
        Font.MONO -> R.layout.widget_clock_mono
        Font.SANS -> R.layout.widget_clock_sans
    }
    val rv = RemoteViews(context.packageName, layout).apply {
        val pattern = if (d.settings.use24h) "HH:mm" else "h:mm"
        setCharSequence(R.id.clock_time, "setFormat12Hour", pattern)
        setCharSequence(R.id.clock_time, "setFormat24Hour", pattern)
        setTextColor(R.id.clock_time, d.p.text.toInt())
        setTextViewTextSize(R.id.clock_time, TypedValue.COMPLEX_UNIT_SP, timeSp.toFloat())
        setViewVisibility(R.id.clock_time, if (time) android.view.View.VISIBLE else android.view.View.GONE)
        setTextColor(R.id.clock_date, d.p.subtle.toInt())
        setTextViewTextSize(R.id.clock_date, TypedValue.COMPLEX_UNIT_SP, if (time) 14f else 18f)
        setViewVisibility(R.id.clock_date, if (date) android.view.View.VISIBLE else android.view.View.GONE)
        val showAmpm = ampm && time && !d.settings.use24h
        setViewVisibility(R.id.clock_ampm, if (showAmpm) android.view.View.VISIBLE else android.view.View.GONE)
        setTextColor(R.id.clock_ampm, d.p.text.toInt())
        setTextViewTextSize(R.id.clock_ampm, TypedValue.COMPLEX_UNIT_SP, timeSp * 0.38f)
        setViewVisibility(R.id.clock_city, if (city) android.view.View.VISIBLE else android.view.View.GONE)
        if (city) {
            val name = d.forecast?.place?.name.orEmpty()
            val patterns = cityClockPatterns(name, d.settings.use24h)
            val longest = patterns.firstOrNull { p ->
                // Measured with a wide time in place of the running one.
                fit.width(p.replace("EEE", "Wed").replace("h:mm a", "10:00 PM").replace("HH:mm", "00:00").replace("'", ""), 12) <= cityWidth
            } ?: patterns.last()
            setString(R.id.clock_city, "setTimeZone", d.cityZone)
            setCharSequence(R.id.clock_city, "setFormat12Hour", longest)
            setCharSequence(R.id.clock_city, "setFormat24Hour", longest)
            setTextColor(R.id.clock_city, d.p.subtle.toInt())
            setTextViewTextSize(R.id.clock_city, TypedValue.COMPLEX_UNIT_SP, 12f)
        }
    }
    // Without a set height the embedded clock takes all the room it is given.
    val h = (if (time) fit.grow(timeSp + 8, timeSp) else 0f) + (if (date) (if (time) fit.date else fit.grow(26, 18)) else 0f) + (if (city) fit.city else 0f)
    AndroidRemoteViews(rv, GlanceModifier.height(h.dp))
}

@Composable
private fun NowRow(context: Context, d: WData, f: Forecast, c: NowWeather, parts: Set<Part>, fit: Fit, width: Float) {
    val today = d.today
    val temp = tempText(c.tempC, d.settings.tempUnit)
    val colWidth = (width - 44 - 10 - fit.width(temp, 34) - 12 - 2f).coerceAtLeast(0f)
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(context, d, c.code, c.isDay, 44.dp)
        Spacer(GlanceModifier.width(10.dp))
        Txt(d, temp, 34.sp)
        Spacer(GlanceModifier.width(12.dp))
        Column(GlanceModifier.defaultWeight()) {
            val cond = label(d, conditionLabel(c.code, c.isDay))
            val condSp = when {
                fit.width(cond, 14, bold = true) <= colWidth -> 14
                fit.width(cond, 12, bold = true) <= colWidth -> 12
                else -> 0
            }
            if (condSp > 0) Txt(d, cond, condSp.sp, bold = true)
            val sub = fitJoined(listOfNotNull(
                d.age,
                today?.takeIf { Part.HIGH_LOW in parts }?.let { "H ${tempText(it.maxC, d.settings.tempUnit)}  L ${tempText(it.minC, d.settings.tempUnit)}" },
                today?.takeIf { Part.RAIN in parts && it.rainChance >= 20 }?.let { "Rain ${it.rainChance}%" },
                f.place.name.takeIf { Part.PLACE in parts },
            ), colWidth) { fit.width(it, 12) }
            if (sub.isNotEmpty()) Txt(d, sub, 12.sp, subtle = true)
        }
    }
}

@Composable
private fun HoursRow(context: Context, d: WData, f: Forecast, n: Int, rain: Boolean) {
    val start = placeNow(f.utcOffsetSeconds).withMinute(0).withSecond(0)
    val hours = f.hours.filter { !parseLocal(it.time).isBefore(start) }.take(n)
    Row(GlanceModifier.fillMaxWidth()) {
        hours.forEach { h ->
            Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(d, if (h === hours.first()) "Now" else hourLabel(h.time, d.settings.use24h), 11.sp, subtle = true)
                Icon(context, d, h.code, h.isDay, 22.dp)
                Txt(d, tempText(h.tempC, d.settings.tempUnit), 13.sp, bold = true)
                if (rain) Txt(d, if (h.rainChance >= 20) "${h.rainChance}%" else " ", 10.sp, accent = true)
            }
        }
    }
}

@Composable
private fun DaysRows(context: Context, d: WData, f: Forecast, n: Int, rain: Boolean) {
    val today = placeNow(f.utcOffsetSeconds).toLocalDate()
    f.days.filter { !java.time.LocalDate.parse(it.date).isBefore(today) }.take(n).forEach { day ->
        Row(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(GlanceModifier.defaultWeight()) { Txt(d, dayLabel(day.date, today), 14.sp) }
            if (rain) Txt(d, if (day.rainChance >= 20) "${day.rainChance}%  " else "", 11.sp, accent = true)
            Icon(context, d, day.code, true, 22.dp)
            Spacer(GlanceModifier.width(12.dp))
            Txt(d, tempText(day.minC, d.settings.tempUnit), 14.sp, subtle = true)
            Spacer(GlanceModifier.width(8.dp))
            Txt(d, tempText(day.maxC, d.settings.tempUnit), 14.sp, bold = true)
        }
    }
}

private fun label(d: WData, s: String) = if (d.skin.upperLabels) s.uppercase() else s

@Composable
private fun Icon(context: Context, d: WData, code: Int, isDay: Boolean, size: Dp) {
    val (res, isArt) = iconFor(context, d.skin, code, isDay, size < d.skin.miniBelow.dp)
    Image(
        ImageProvider(res), conditionLabel(code, isDay), GlanceModifier.size(size),
        colorFilter = if (isArt) null else ColorFilter.tint(ColorProvider(Color(d.p.icon))),
    )
}

@Composable
private fun Txt(d: WData, s: String, size: TextUnit, subtle: Boolean = false, bold: Boolean = false, accent: Boolean = false) = Text(
    s, maxLines = 1,
    style = TextStyle(
        color = ColorProvider(Color(if (accent) d.p.accentText else if (subtle) d.p.subtle else d.p.text)),
        fontSize = size,
        fontWeight = if (bold) FontWeight.Medium else FontWeight.Normal,
        fontFamily = when (d.skin.font) { Font.SERIF -> FontFamily.Serif; Font.MONO -> FontFamily.Monospace; Font.SANS -> FontFamily.SansSerif },
    ),
)
