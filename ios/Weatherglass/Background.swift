import BackgroundTasks
import UserNotifications
import WidgetKit

// Background refresh for alerts and widgets. iOS decides when it runs (often
// every hour or two for an app that is used, less for one that is not), so
// these notifications are best effort. Severe weather alerts also show at the
// top of the app whenever it opens. Rain starting soon needs a check every
// 15 minutes, which iOS does not allow, so the iPhone app does not offer it.

enum Background {
    static let taskId = "com.peerloom.weatherglass.refresh"

    static func register() {
        UNUserNotificationCenter.current().delegate = NotificationShower.shared
        BGTaskScheduler.shared.register(forTaskWithIdentifier: taskId, using: nil) { task in
            guard let task = task as? BGAppRefreshTask else { return }
            schedule()
            let work = Task {
                await run()
                task.setTaskCompleted(success: true)
            }
            task.expirationHandler = { work.cancel() }
        }
    }

    /// Ask iOS to wake the app in about an hour, or not at all when no widget and no alert uses it.
    static func schedule() {
        WidgetCenter.shared.getCurrentConfigurations { widgets in
            let hasWidget = (try? widgets.get().isEmpty) != true
            guard Store.shared.settings.needsBackground(hasWidget: hasWidget) else {
                BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: taskId)
                return
            }
            let req = BGAppRefreshTaskRequest(identifier: taskId)
            req.earliestBeginDate = Date(timeIntervalSinceNow: 60 * 60)
            try? BGTaskScheduler.shared.submit(req)
        }
    }

    static func run() async {
        let store = Store.shared
        let s = store.settings
        let places = store.places.filter(\.located)
        let selected = store.selectedPlace()
        var forecast: Forecast?
        var found: [String: [Alert]] = [:]
        // The forecast for the selected place and the warnings for all of them,
        // at the same time: iOS gives the app about 30 seconds.
        await withTaskGroup(of: (Place, Forecast?, [Alert]?).self) { group in
            for p in places where p == selected || s.alerts {
                group.addTask {
                    if p == selected, let f = await store.refreshIfStale(p, maxAge: 20 * 60) { return (p, f, f.alertsFailed == true ? nil : f.alerts) }
                    return (p, nil, s.alerts ? await store.alerts(p) : nil)
                }
            }
            for await (p, f, a) in group {
                if let f { forecast = f }
                found[p.id] = a
            }
        }
        if forecast != nil { WidgetCenter.shared.reloadAllTimelines() }
        if s.alerts { await Notifier.newAlerts(places.compactMap { p in found[p.id].map { (p, $0) } }, notify: true) }
        if s.freezeAlert, let f = forecast { Notifier.freeze(f, thresholdC: s.freezeAtC) }
    }
}

/// Shows Weatherglass's own notifications while the app is open too.
final class NotificationShower: NSObject, ObservableObject, UNUserNotificationCenterDelegate {
    static let shared = NotificationShower()
    /// The place of the warning that was tapped.
    @Published var tapped: String?

    @MainActor func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse) async {
        tapped = r.notification.request.content.userInfo["place"] as? String
    }

    func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .sound, .list]
    }
}

enum Notifier {
    static func requestPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }

    /// Notify about alerts not seen before, once for an alert that covers
    /// several places. In the app (notify false) they are only marked seen,
    /// since the banner is already on screen.
    @MainActor static func newAlerts(_ found: [(Place, [Alert])], notify: Bool) {
        let store = Store.shared
        var seen = store.defaults.stringArray(forKey: "seenAlerts") ?? []
        var new: [(alert: Alert, places: [Place])] = []
        for (p, alerts) in found {
            for a in unseen(seen, p, alerts) {
                if let i = new.firstIndex(where: { $0.alert.key == a.key }) { new[i].places.append(p) } else { new.append((a, [p])) }
            }
            seen = seenAfter(seen, store.places, p, alerts)
        }
        store.defaults.set(seen, forKey: "seenAlerts")
        guard notify else { return }
        for (a, places) in new {
            post(id: a.key, title: a.event, body: a.headline, critical: ["Extreme", "Severe"].contains(a.severity), places: places)
        }
    }

    /// Freeze tonight: checked from 4 pm to 10 pm place time, once a day, for
    /// the lowest temperature until 10 am tomorrow (as on Android).
    static func freeze(_ f: Forecast, thresholdC: Double) {
        let now = placeNow(f.utcOffsetSeconds)
        let utc = { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "UTC")!; return c }()
        let hour = utc.component(.hour, from: now)
        guard (16...21).contains(hour) else { return }
        let today = dayString(now)
        let d = Store.shared.defaults
        guard d.string(forKey: "lastFreezeDate") != today else { return }
        let startOfHour = utc.date(bySettingHour: hour, minute: 0, second: 0, of: now)!
        let until = utc.date(byAdding: .day, value: 1, to: utc.date(bySettingHour: 10, minute: 0, second: 0, of: now)!)!
        let low = f.hours.compactMap { h in parseLocal(h.time).map { ($0, h) } }
            .filter { $0.0 >= startOfHour && $0.0 <= until }
            .min { $0.1.tempC < $1.1.tempC }
        guard let (_, h) = low, h.tempC <= thresholdC else { return }
        d.set(today, forKey: "lastFreezeDate")
        let s = Store.shared.settings
        post(id: "freeze-\(today)", title: "Freeze tonight",
             body: "Low of \(tempText(h.tempC, s.tempUnit)) around \(hourLabel(h.time, use24h: s.use24h)) in \(f.place.name).", critical: false)
    }

    private static func post(id: String, title: String, body: String, critical: Bool, places: [Place] = []) {
        let c = UNMutableNotificationContent()
        c.title = title
        c.body = body
        c.sound = .default
        if let first = places.first {
            c.subtitle = places.map(\.name).joined(separator: ", ")
            c.userInfo = ["place": first.id]
        }
        if critical { c.interruptionLevel = .timeSensitive }
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: c, trigger: nil))
    }
}
