import CoreLocation
import SwiftUI
import WidgetKit

// The app's state: places, settings and the forecast on screen. Refreshes
// when the app comes to the front, skipping the network for a forecast under
// 10 minutes old, and tells the widgets when there is a new one.

/// Why there is no new forecast.
enum Problem { case locationOff, noLocation, noForecast }

@MainActor
final class AppModel: NSObject, ObservableObject, CLLocationManagerDelegate {
    private let store = Store.shared
    @Published var places: [Place] = []
    @Published var selected = 0
    @Published var settings: Settings
    @Published var forecast: Forecast?
    @Published var problem: Problem?
    @Published var results: [Place] = []
    @Published var searchFailed = false
    /// Goes up each time the app goes to the background, so the opening animation plays once per open.
    @Published var opens = 0
    private let location = CLLocationManager()
    /// When the phone last said where it is.
    private var locatedAt = Date.distantPast
    private var askedForLocation = false
    private var searchTask: Task<Void, Never>?
    /// The place the forecast is loading for. Another place can be picked meanwhile and loads at once.
    private var loading: String?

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
        guard let p = place, loading != p.id else { return }
        problem = nil
        // Look up "My location" again after 15 minutes, also while another place
        // is on screen, because its warnings are checked too. When it is on
        // screen, the answer (below) refreshes it.
        if locate, places.contains(where: \.isCurrent), Date().timeIntervalSince(locatedAt) > 15 * 60, requestLocation(), p.isCurrent { return }
        guard p.located else { return }
        loading = p.id
        defer { if loading == p.id { loading = nil } }
        do {
            let f: Forecast
            if !force, let c = store.load(p), c.place == p, c.alertsFailed != true, Date().timeIntervalSince1970 * 1000 - c.fetchedAt < 600_000 { f = c }
            else { f = try await store.refresh(p) }
            if place?.id == p.id { forecast = f }
            markSeen(p, f)
            WidgetCenter.shared.reloadAllTimelines()
            // Alerts are on by default, so ask for notifications once the first
            // place is there (iOS asks only once). Debug builds launched with
            // -screenshots YES skip the prompt, for App Store screenshots.
            if settings.alerts && !UserDefaults.standard.bool(forKey: "screenshots") { Notifier.requestPermission() }
        } catch {
            guard place?.id == p.id else { return }
            problem = .noForecast
            if let f = store.load(p) { forecast = f; markSeen(p, f) } // may have new warnings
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
        loading = nil
        Task { await refresh() }
    }

    private func idle() async { while loading != nil, loading == place?.id { try? await Task.sleep(nanoseconds: 200_000_000) } }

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
        searchFailed = false
        guard q.trimmingCharacters(in: .whitespaces).count >= 2 else { results = []; return }
        searchTask = Task {
            try? await Task.sleep(nanoseconds: 300_000_000)
            if Task.isCancelled { return }
            let found = try? await OpenMeteo.search(q)
            if Task.isCancelled { return }
            results = found ?? []
            searchFailed = found == nil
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
            if onScreen && place?.located == false { problem = .locationOff }
            return false
        default:
            location.requestLocation()
            return true
        }
    }

    nonisolated func locationManagerDidChangeAuthorization(_ m: CLLocationManager) {
        Task { @MainActor in
            // Also called at launch, when refresh asks for the location itself.
            guard askedForLocation, m.authorizationStatus != .notDetermined else { return }
            askedForLocation = false
            if [.authorizedWhenInUse, .authorizedAlways].contains(m.authorizationStatus) { m.requestLocation() }
            else if place?.isCurrent == true && place?.located == false { problem = .locationOff }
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
            if place?.located == false { problem = .noLocation }
            else { await refreshMyLocation(force: false) } // the last known spot
        }
    }
}
