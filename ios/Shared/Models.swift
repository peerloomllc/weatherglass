import Foundation

// The same forecast model as the Android app (data/Model.kt). Everything is
// stored in metric (°C, km/h, mm) and converted for display.

struct Place: Codable, Hashable, Identifiable {
    var name: String
    var lat: Double
    var lon: Double
    var region: String = ""
    /// The "My location" entry. Its lat/lon is the last fix while the app was open.
    var isCurrent: Bool = false
    var id: String { isCurrent ? "current" : String(format: "%.3f,%.3f", lat, lon) }
    /// False for "My location" until the phone has found where it is.
    var located: Bool { !(isCurrent && lat == 0 && lon == 0) }
}

struct Current: Codable {
    var time: String
    var tempC: Double
    var feelsC: Double
    var humidity: Int
    var windKmh: Double
    var windDir: Int
    var code: Int
    var isDay: Bool
}

struct Hour: Codable {
    var time: String // local ISO, e.g. 2026-11-25T14:00
    var tempC: Double
    var rainChance: Int
    var rainMm: Double
    var code: Int
    var isDay: Bool
}

struct Day: Codable {
    var date: String // 2026-11-25
    var code: Int
    var maxC: Double
    var minC: Double
    var rainChance: Int
    var sunrise: String
    var sunset: String
    var uvMax: Double
    var sunHours: Double = 0
    /// Rain and melted snow for the whole day, midnight to midnight (nil in forecasts saved before this was added).
    var rainMm: Double?
}

struct Quarter: Codable {
    var time: String
    var rainMm: Double
}

struct Alert: Codable, Identifiable {
    var id: String
    var event: String
    var headline: String
    var severity: String
    var ends: String?
    var description: String = ""
    /// The weather service's number for the warning. Every update of it has a new id and the same number.
    var number: String?
    var key: String { number ?? id }
}

struct Forecast: Codable {
    var place: Place
    var fetchedAt: Double // epoch millis, as on Android
    var utcOffsetSeconds: Int
    var current: Current
    var hours: [Hour]
    var days: [Day]
    var quarters: [Quarter]
    var alerts: [Alert] = []
    /// True when the last check for warnings failed, so `alerts` holds the ones from before.
    var alertsFailed: Bool?
}

enum TempUnit: String, Codable, CaseIterable { case F, C }
enum WindUnit: String, Codable, CaseIterable {
    case MPH, KMH, MS
    var label: String { switch self { case .MPH: "mph"; case .KMH: "km/h"; case .MS: "m/s" } }
}

struct Settings: Codable, Equatable {
    var tempUnit: TempUnit
    var windUnit: WindUnit
    var use24h: Bool
    var skin: String = "mono"
    var alerts: Bool = true
    var animate: Bool = true
    var freezeAlert: Bool = false
    var freezeAtC: Double = 0

    static var defaults: Settings {
        let us = ["US", "LR", "MM"].contains(Locale.current.region?.identifier ?? "")
        return Settings(tempUnit: us ? .F : .C, windUnit: us ? .MPH : .KMH, use24h: !us)
    }

    /// Whether anything uses the hourly check: a widget on the phone or an alert.
    func needsBackground(hasWidget: Bool) -> Bool { hasWidget || alerts || freezeAlert }

    // Older saved settings lack newer fields; fill them with defaults.
    init(tempUnit: TempUnit, windUnit: WindUnit, use24h: Bool, skin: String = "mono", alerts: Bool = true, animate: Bool = true) {
        self.tempUnit = tempUnit; self.windUnit = windUnit; self.use24h = use24h; self.skin = skin; self.alerts = alerts; self.animate = animate
    }

    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        tempUnit = try c.decode(TempUnit.self, forKey: .tempUnit)
        windUnit = try c.decode(WindUnit.self, forKey: .windUnit)
        use24h = try c.decode(Bool.self, forKey: .use24h)
        skin = try c.decodeIfPresent(String.self, forKey: .skin) ?? "mono"
        alerts = try c.decodeIfPresent(Bool.self, forKey: .alerts) ?? true
        animate = try c.decodeIfPresent(Bool.self, forKey: .animate) ?? true
        freezeAlert = try c.decodeIfPresent(Bool.self, forKey: .freezeAlert) ?? false
        freezeAtC = try c.decodeIfPresent(Double.self, forKey: .freezeAtC) ?? 0
    }
}
