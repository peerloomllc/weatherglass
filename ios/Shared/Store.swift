import Foundation

// Settings, places and the last forecast for each place, shared with the
// widgets through the app group. Places, warning state and forecasts live in
// excluded folders so iCloud and device backups skip them; settings stay in
// UserDefaults so skin and units survive a restore.

let appGroup = "group.com.peerloom.weatherglass"

final class Store {
    static let shared = Store()
    private let defaults = UserDefaults(suiteName: appGroup) ?? .standard
    private let dir: URL
    private let localDir: URL

    init() {
        let base = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)
            ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        dir = Self.excludedDir(base.appendingPathComponent("forecasts", isDirectory: true))
        localDir = Self.excludedDir(base.appendingPathComponent("local", isDirectory: true))
        migrateFromDefaults()
    }

    private static func excludedDir(_ url: URL) -> URL {
        var u = url
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        var rv = URLResourceValues()
        rv.isExcludedFromBackup = true
        try? u.setResourceValues(rv)
        return u
    }

    /// Move location-bearing keys written by older versions out of UserDefaults
    /// so they drop out of future iCloud backups.
    private func migrateFromDefaults() {
        if let d = defaults.data(forKey: "places") {
            let u = localFile("places")
            if FileManager.default.fileExists(atPath: u.path) || (try? d.write(to: u, options: .atomic)) != nil {
                defaults.removeObject(forKey: "places")
            }
        }
        if defaults.object(forKey: "selected") != nil {
            if FileManager.default.fileExists(atPath: localFile("selected").path) || encodeLocal(defaults.integer(forKey: "selected"), "selected") {
                defaults.removeObject(forKey: "selected")
            }
        }
        if let seen = defaults.stringArray(forKey: "seenAlerts") {
            if FileManager.default.fileExists(atPath: localFile("seenAlerts").path) || encodeLocal(seen, "seenAlerts") {
                defaults.removeObject(forKey: "seenAlerts")
            }
        }
        if let date = defaults.string(forKey: "lastFreezeDate") {
            if FileManager.default.fileExists(atPath: localFile("lastFreezeDate").path) || encodeLocal(date, "lastFreezeDate") {
                defaults.removeObject(forKey: "lastFreezeDate")
            }
        }
    }

    var settings: Settings {
        get { decode(Settings.self, "settings") ?? .defaults }
        set { encode(newValue, "settings") }
    }

    var places: [Place] {
        get { decodeLocal([Place].self, "places") ?? [] }
        set { encodeLocal(newValue, "places") }
    }

    var selected: Int {
        get { decodeLocal(Int.self, "selected") ?? 0 }
        set { encodeLocal(newValue, "selected") }
    }

    var seenAlerts: [String] {
        get { decodeLocal([String].self, "seenAlerts") ?? [] }
        set { encodeLocal(newValue, "seenAlerts") }
    }

    var lastFreezeDate: String? {
        get { decodeLocal(String.self, "lastFreezeDate") }
        set {
            if let v = newValue { encodeLocal(v, "lastFreezeDate") }
            else { try? FileManager.default.removeItem(at: localFile("lastFreezeDate")) }
        }
    }

    func selectedPlace() -> Place? { let p = places; return p[safe: selected] ?? p.first }

    private func file(_ p: Place) -> URL {
        dir.appendingPathComponent(p.isCurrent ? "current.json" : String(format: "%.3f_%.3f.json", p.lat, p.lon))
    }

    func load(_ p: Place) -> Forecast? {
        guard let d = try? Data(contentsOf: file(p)) else { return nil }
        return try? JSONDecoder().decode(Forecast.self, from: d)
    }

    func save(_ f: Forecast) {
        if let d = try? JSONEncoder().encode(f) { try? d.write(to: file(f.place), options: .atomic) }
    }

    func drop(_ p: Place) { try? FileManager.default.removeItem(at: file(p)) }

    /// Download a fresh forecast (and US alerts) and save it.
    func refresh(_ p: Place) async throws -> Forecast {
        let old = load(p)
        var alerts: [Alert] = [], failed: Bool?
        if settings.alerts {
            do { alerts = try await Nws.fetch(p) } catch {
                // A failed check says nothing about the warnings we have, so keep them.
                alerts = activeAlerts(old?.alerts ?? [])
                failed = true
            }
        }
        func withAlerts(_ f: Forecast) -> Forecast { var n = f; n.alerts = alerts; n.alertsFailed = failed; return n }
        do {
            let f = withAlerts(try await OpenMeteo.fetch(p))
            save(f)
            return f
        } catch {
            // No forecast, but the warnings are checked apart from it.
            if let old { save(withAlerts(old)) }
            throw error
        }
    }

    /// Checks only the warnings, for places that are not on screen. Nil when the check fails.
    func alerts(_ p: Place) async -> [Alert]? {
        guard let found = try? await Nws.fetch(p) else { return nil }
        if var f = load(p) { f.alerts = found; f.alertsFailed = nil; save(f) }
        return found
    }

    /// The saved forecast if it is younger than maxAge seconds, otherwise a fresh one.
    func refreshIfStale(_ p: Place, maxAge: TimeInterval) async -> Forecast? {
        let cached = load(p)
        if let c = cached, Date().timeIntervalSince1970 * 1000 - c.fetchedAt < maxAge * 1000 { return c }
        return (try? await refresh(p)) ?? load(p)
    }

    private func decode<T: Decodable>(_ t: T.Type, _ key: String) -> T? {
        defaults.data(forKey: key).flatMap { try? JSONDecoder().decode(t, from: $0) }
    }

    private func encode<T: Encodable>(_ v: T, _ key: String) {
        if let d = try? JSONEncoder().encode(v) { defaults.set(d, forKey: key) }
    }

    private func localFile(_ key: String) -> URL { localDir.appendingPathComponent(key + ".json") }

    private func decodeLocal<T: Decodable>(_ t: T.Type, _ key: String) -> T? {
        (try? Data(contentsOf: localFile(key))).flatMap { try? JSONDecoder().decode(t, from: $0) }
    }

    @discardableResult
    private func encodeLocal<T: Encodable>(_ v: T, _ key: String) -> Bool {
        guard let d = try? JSONEncoder().encode(v) else { return false }
        return (try? d.write(to: localFile(key), options: .atomic)) != nil
    }
}
