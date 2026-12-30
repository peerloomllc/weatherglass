import CoreLocation
import SwiftUI
import WidgetKit

// The app's state: places, settings and the forecast on screen. Refreshes
// when the app comes to the front, skipping the network for a forecast under
// 10 minutes old, and tells the widgets when there is a new one.

@MainActor
final class AppModel: NSObject, ObservableObject, CLLocationManagerDelegate {
    private let store = Store.shared
    @Published var places: [Place] = []
    @Published var selected = 0
    @Published var settings: Settings
    @Published var forecast: Forecast?
    @Published var refreshing = false
    @Published var error: String?
    @Published var results: [Place] = []
    /// Goes up each time the app goes to the background, so the opening animation plays once per open.
    @Published var opens = 0
    private let location = CLLocationManager()
    /// When the phone last said where it is.
    private var locatedAt = Date.distantPast
    private var askedForLocation = false
    private var searchTask: Task<Void, Never>?

    override init() {
        settings = store.settings
        super.init()
        #if DEBUG
        // Testing on the Simulator: launch with -seedPlace "Name,lat,lon" (and
        // optionally -seedSkin id) to start with a place without tapping.
        if let seed = UserDefaults.standard.string(forKey: "seedPlace") {
            let f = seed.split(separator: ",").map(String.init)
            if f.count == 3, let lat = Double(f[1]), let lon = Double(f[2]) {
                store.places = [Place(name: f[0], lat: lat, lon: lon)]
                store.selected = 0
            }
        }
        // -testAlerts YES: turn on freeze tonight with a threshold of 30 °C (so
        // it fires in the evening whatever the weather) and run the background
        // check a few seconds after launch, to see its notification.
        if UserDefaults.standard.bool(forKey: "testAlerts") {
            var s = store.settings; s.freezeAlert = true; s.freezeAtC = 30; store.settings = s
            store.defaults.removeObject(forKey: "lastFreezeDate")
            Task { try? await Task.sleep(nanoseconds: 4_000_000_000); await Background.run() }
        }
        if let skin = UserDefaults.standard.string(forKey: "seedSkin") {
            var s = store.settings; s.skin = skin; store.settings = s; settings = s
        }
        #endif
        places = store.places
        selected = min(store.selected, max(places.count - 1, 0))
        forecast = store.selectedPlace().flatMap { store.load($0) }
        location.delegate = self
        location.desiredAccuracy = kCLLocationAccuracyKilometer
    }

    var place: Place? { places[safe: selected] ?? places.first }

    func refresh(force: Bool = false, locate: Bool = true) async {
        guard let p = place, !refreshing else { return }
        // Look up "My location" again after 15 minutes, also while another place
        // is on screen, because its warnings are checked too. When it is on
        // screen, the answer (below) refreshes it.
        if locate, places.contains(where: \.isCurrent), Date().timeIntervalSince(locatedAt) > 15 * 60, requestLocation(), p.isCurrent { return }
        guard p.located else { return }
        refreshing = true
        defer { refreshing = false }
        do {
            let f: Forecast
            if !force, let c = store.load(p), c.place == p, c.alertsFailed != true, Date().timeIntervalSince1970 * 1000 - c.fetchedAt < 600_000 { f = c }
            else { f = try await store.refresh(p) }
            if place?.id == p.id { forecast = f }
            error = nil
            markSeen(p, f)
            WidgetCenter.shared.reloadAllTimelines()
            // Alerts are on by default, so ask for notifications once the first
            // place is there (iOS asks only once). Debug builds launched with
            // -screenshots YES skip the prompt, for App Store screenshots.
            if settings.alerts && !UserDefaults.standard.bool(forKey: "screenshots") { Notifier.requestPermission() }
        } catch {
            self.error = "Couldn't update. Showing the last forecast."
            if place?.id == p.id, let f = store.load(p) { forecast = f; markSeen(p, f) } // may have new warnings
        }
    }

    /// The banner shows these, so the background check does not send them later.
    private func markSeen(_ p: Place, _ f: Forecast) {
        if place?.id == p.id && f.alertsFailed != true { Notifier.newAlerts([(p, f.alerts)], notify: false) }
    }

    /// Opens the place a warning was sent for.
    func open(_ id: String) {
        if let i = places.firstIndex(where: { $0.id == id }) { select(i) }
    }

    func select(_ i: Int) {
        selected = i
        store.selected = i
        forecast = place.flatMap { store.load($0) }
        Task { await idle(); await refresh() }
    }

    private func idle() async { while refreshing { try? await Task.sleep(nanoseconds: 200_000_000) } }

    func add(_ p: Place) {
        if let i = places.firstIndex(where: { $0.id == p.id }) { select(i); return }
        places.append(p)
        store.places = places
        results = []
        select(places.count - 1)
    }

    func remove(_ i: Int) {
        let p = places.remove(at: i)
        store.drop(p)
        store.places = places
        select(min(selected, max(places.count - 1, 0)))
    }

    func addCurrentLocation() {
        if let i = places.firstIndex(where: { $0.isCurrent }) { select(i); return }
        places.insert(Place(name: "My location", lat: 0, lon: 0, isCurrent: true), at: 0)
        store.places = places
        select(0)
    }

    func update(_ s: Settings) {
        let alertsOn = s.alerts && !settings.alerts
        if (s.alerts && !settings.alerts) || (s.freezeAlert && !settings.freezeAlert) { Notifier.requestPermission() }
        settings = s
        store.settings = s
        WidgetCenter.shared.reloadAllTimelines()
        if alertsOn { Task { await refresh(force: true) } }
    }

    func search(_ q: String) {
        searchTask?.cancel()
        guard q.trimmingCharacters(in: .whitespaces).count >= 2 else { results = []; return }
        searchTask = Task {
            try? await Task.sleep(nanoseconds: 300_000_000)
            if Task.isCancelled { return }
            results = (try? await OpenMeteo.search(q)) ?? []
        }
    }

    /// Approximate location only, and only while the app is open. True when an answer is on its way.
    private func requestLocation() -> Bool {
        let onScreen = place?.isCurrent == true
        switch location.authorizationStatus {
        case .notDetermined:
            if onScreen { askedForLocation = true; location.requestWhenInUseAuthorization() }
            return false
        case .denied, .restricted:
            if onScreen && place?.located == false { error = "Location is off for Weatherglass. Turn it on in Settings, or pick a city." }
            return false
        default:
            location.requestLocation()
            return true
        }
    }

    nonisolated func locationManagerDidChangeAuthorization(_ m: CLLocationManager) {
        Task { @MainActor in
            // Also called at launch, when refresh asks for the location itself.
            if askedForLocation && [.authorizedWhenInUse, .authorizedAlways].contains(m.authorizationStatus) {
                askedForLocation = false
                m.requestLocation()
            }
        }
    }

    nonisolated func locationManager(_ m: CLLocationManager, didUpdateLocations locs: [CLLocation]) {
        guard let l = locs.last else { return }
        Task { @MainActor in
            guard let i = places.firstIndex(where: { $0.isCurrent }) else { return }
            // Two decimals (about 1 km) is all the forecast needs.
            let lat = (l.coordinate.latitude * 100).rounded() / 100, lon = (l.coordinate.longitude * 100).rounded() / 100
            places[i].lat = lat
            places[i].lon = lon
            store.places = places
            locatedAt = Date()
            await refreshMyLocation(force: true)
        }
    }

    private func refreshMyLocation(force: Bool) async {
        await idle()
        if place?.isCurrent == true { await refresh(force: force, locate: false) }
    }

    nonisolated func locationManager(_ m: CLLocationManager, didFailWithError e: Error) {
        Task { @MainActor in
            guard place?.isCurrent == true else { return }
            if place?.located == false { error = "Couldn't get your location. Pick a city instead." }
            else { await refreshMyLocation(force: false) } // the last known spot
        }
    }
}
