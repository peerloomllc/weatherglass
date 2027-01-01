package com.peerloom.weatherglass.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.peerloom.weatherglass.R
import com.peerloom.weatherglass.data.Alert
import com.peerloom.weatherglass.data.alertKind
import com.peerloom.weatherglass.data.Forecast
import com.peerloom.weatherglass.data.Nws
import com.peerloom.weatherglass.data.Place
import com.peerloom.weatherglass.data.Prefs
import com.peerloom.weatherglass.data.Repo
import com.peerloom.weatherglass.data.Settings
import com.peerloom.weatherglass.data.freezeTonight
import com.peerloom.weatherglass.data.hourLabel
import com.peerloom.weatherglass.data.placeNow
import com.peerloom.weatherglass.data.rainSoon
import com.peerloom.weatherglass.data.tempText
import com.peerloom.weatherglass.ui.MainActivity
import com.peerloom.weatherglass.widget.Widgets
import java.util.concurrent.TimeUnit

// Background refresh for the widgets and alerts: hourly, or every 15 minutes
// while the rain-soon alert is on. Downloads the forecast for the selected
// place and checks the warnings for every saved place. Uses the saved
// coordinates and never asks for location in the background.
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = Repo(applicationContext)
        val places = repo.prefs.places.filter { it.located }
        val selected = repo.prefs.selectedPlace()?.takeIf { it.located }
        val s = repo.prefs.settings
        val f = selected?.let { repo.refreshIfStale(it, (if (s.rainSoonAlert) 12 else 20) * 60_000L) }
        if (f != null) Widgets.updateAll(applicationContext)
        if (s.alerts) {
            // Each new warning with the places it reaches, so one that covers two of them is sent once.
            val new = linkedMapOf<String, Pair<Alert, MutableList<Place>>>()
            places.forEach { p ->
                val found = if (p == selected && f != null) f.alerts.takeUnless { f.alertsFailed } else repo.alerts(p)
                repo.prefs.markSeen(p, found?.filter { alertKind(it.event) !in s.mutedKinds } ?: return@forEach)
                    .forEach { a -> new.getOrPut(a.key) { a to mutableListOf() }.second += p }
            }
            new.values.forEach { (a, where) -> notifyWarning(a, where) }
            new.values.minByOrNull { (a, _) -> Nws.severityRank(a.severity) }?.let { (a, where) -> notifyWarning(a, where, bundle = true) }
        }
        if (f != null) yourAlerts(repo, f, s)
        return if (selected != null && f == null) Result.retry() else Result.success()
    }

    /** The alerts people switch on themselves: freeze tonight and rain soon. */
    private fun yourAlerts(repo: Repo, f: Forecast, s: Settings) {
        val now = placeNow(f.utcOffsetSeconds)
        val where = f.place.name
        if (s.freezeAlert) {
            freezeTonight(f, now, s.freezeAtC, repo.prefs.lastFreezeDate)?.let { fr ->
                repo.prefs.lastFreezeDate = now.toLocalDate().toString()
                val at = hourLabel(fr.at.toString(), s.use24h)
                notify(MINE, 2001, "Freeze tonight", "Low of ${tempText(fr.lowC, s.tempUnit)} around $at in $where.", R.drawable.wx_snow)
            }
        }
        if (s.rainSoonAlert) {
            val nowMs = System.currentTimeMillis()
            rainSoon(f, now, nowMs, repo.prefs.lastRainSoon)?.let { r ->
                repo.prefs.lastRainSoon = nowMs
                val word = if (r.snow) "Snow" else "Rain"
                val mins = (((r.minutes + 2) / 5) * 5).coerceAtLeast(5)
                notify(MINE, 2002, "$word soon", "$word starting in about $mins minutes in $where.", if (r.snow) R.drawable.wx_snow else R.drawable.wx_rain)
            }
        }
    }

    private fun notify(channel: String, id: Int, title: String, text: String, icon: Int) {
        val ctx = applicationContext
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(icon).setContentTitle(title).setContentText(text)
            .setContentIntent(open).setAutoCancel(true).build()
        NotificationManagerCompat.from(ctx).notify(id, n)
    }

    /**
     * One official warning. A tap opens the (first) place it is for. Android
     * shows several as one bundle: a tap on [bundle] opens this place too and
     * leaves the others there.
     */
    private fun notifyWarning(a: Alert, places: List<Place>, bundle: Boolean = false) {
        val ctx = applicationContext
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val id = if (bundle) CHANNEL.hashCode() else a.key.hashCode()
        val where = places.joinToString(", ") { it.name }
        val open = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java).putExtra(MainActivity.PLACE, places.first().key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.wx_thunder)
            .setContentTitle(a.event)
            .setContentText(where)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$where\n${a.headline}"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup(CHANNEL)
            .setGroupSummary(bundle)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(open)
            .setAutoCancel(!bundle)
            .build()
        NotificationManagerCompat.from(ctx).notify(id, n)
    }

    companion object {
        const val CHANNEL = "alerts"
        const val MINE = "mine"

        /**
         * Hourly, or every 15 minutes while the rain-soon alert is on. Stops
         * the check when nothing uses it, so call this whenever a setting or
         * the widgets change.
         */
        fun schedule(context: Context) {
            watchFontScale(context)
            val s = Prefs(context).settings
            if (!s.needsBackground(Widgets.placed(context))) {
                WorkManager.getInstance(context).cancelUniqueWork("refresh")
                return
            }
            val minutes = if (s.rainSoonAlert) 15L else 60L
            val req = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        /**
         * Watches the phone's font-scale setting while at least one widget is
         * placed so widgets redraw right away even if Android closed the app.
         */
        fun watchFontScale(context: Context, append: Boolean = false) {
            val wm = WorkManager.getInstance(context)
            if (!Widgets.placed(context)) {
                wm.cancelUniqueWork("font_scale")
                return
            }
            val req = OneTimeWorkRequestBuilder<FontScaleWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .addContentUriTrigger(android.provider.Settings.System.getUriFor(android.provider.Settings.System.FONT_SCALE), false)
                        .setTriggerContentUpdateDelay(0, TimeUnit.MILLISECONDS)
                        .setTriggerContentMaxDelay(1, TimeUnit.SECONDS)
                        .build(),
                )
                .build()
            wm.enqueueUniqueWork(
                "font_scale",
                if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
                req,
            )
        }

        fun createChannel(context: Context) {
            val ch = NotificationChannel(CHANNEL, "Severe weather alerts", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "Official warnings for your saved places in the US."
            val mine = NotificationChannel(MINE, "Your alerts", NotificationManager.IMPORTANCE_DEFAULT)
            mine.description = "Freeze tonight and rain starting soon, when you switch them on in Settings."
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
            nm.createNotificationChannel(mine)
        }
    }
}

class FontScaleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (Widgets.placed(applicationContext)) {
            Widgets.updateAll(applicationContext)
            RefreshWorker.watchFontScale(applicationContext, append = true)
        }
        return Result.success()
    }
}
