import Foundation

// Open-Meteo for forecasts and city search, and the US National Weather
// Service for alerts. Free, no keys. The User-Agent names the app only.

let userAgent = "Weatherglass/0.1 (github.com/peerloomllc/weatherglass)"

struct HttpError: Error { let code: Int }

enum Net {
    static func get(_ url: String, accept: String = "application/json") async throws -> Data {
        var req = URLRequest(url: URL(string: url)!, timeoutInterval: 15)
        req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        req.setValue(accept, forHTTPHeaderField: "Accept")
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard let http = resp as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard (200..<300).contains(http.statusCode) else { throw HttpError(code: http.statusCode) }
        return data
    }
}

enum OpenMeteo {
    static func forecastUrl(_ lat: Double, _ lon: Double) -> String {
        "https://api.open-meteo.com/v1/forecast?latitude=\(lat)&longitude=\(lon)" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,is_day,weather_code,wind_speed_10m,wind_direction_10m" +
            "&hourly=temperature_2m,precipitation_probability,precipitation,weather_code,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max,sunshine_duration,precipitation_sum" +
            "&minutely_15=precipitation&forecast_days=10&forecast_hours=48&forecast_minutely_15=12&timezone=auto"
    }

    static func fetch(_ place: Place) async throws -> Forecast {
        try parse(try await Net.get(forecastUrl(place.lat, place.lon)), place: place)
    }

    static func parse(_ data: Data, place: Place, now: Date = Date()) throws -> Forecast {
        let r = try JSONDecoder().decode(Resp.self, from: data)
        let c = r.current, h = r.hourly, d = r.daily
        return Forecast(
            place: place,
            fetchedAt: now.timeIntervalSince1970 * 1000,
            utcOffsetSeconds: r.utc_offset_seconds ?? 0,
            current: Current(time: c.time, tempC: c.temperature_2m, feelsC: c.apparent_temperature, humidity: c.relative_humidity_2m,
                             windKmh: c.wind_speed_10m, windDir: c.wind_direction_10m, code: c.weather_code, isDay: c.is_day == 1),
            hours: h.time.indices.map { i in
                Hour(time: h.time[i], tempC: h.temperature_2m[i] ?? 0, rainChance: h.precipitation_probability[i] ?? 0,
                     rainMm: h.precipitation[i] ?? 0, code: h.weather_code[i] ?? 3, isDay: (h.is_day[i] ?? 1) == 1)
            },
            days: d.time.indices.map { i in
                Day(date: d.time[i], code: d.weather_code[i] ?? 3, maxC: d.temperature_2m_max[i] ?? 0, minC: d.temperature_2m_min[i] ?? 0,
                    rainChance: d.precipitation_probability_max[i] ?? 0, sunrise: d.sunrise[i] ?? "", sunset: d.sunset[i] ?? "",
                    uvMax: d.uv_index_max[i] ?? 0, sunHours: ((d.sunshine_duration?[safe: i] ?? nil) ?? 0) / 3600,
                    rainMm: d.precipitation_sum?[safe: i] ?? nil)
            },
            quarters: r.minutely_15.map { m in m.time.indices.map { Quarter(time: m.time[$0], rainMm: m.precipitation[$0] ?? 0) } } ?? []
        )
    }

    static func search(_ query: String) async throws -> [Place] {
        let q = query.trimmingCharacters(in: .whitespaces).addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        let data = try await Net.get("https://geocoding-api.open-meteo.com/v1/search?name=\(q)&count=8&format=json")
        let r = try JSONDecoder().decode(GeoResp.self, from: data)
        return (r.results ?? []).map { Place(name: $0.name, lat: $0.latitude, lon: $0.longitude, region: [$0.admin1, $0.country].compactMap { $0 }.joined(separator: ", ")) }
    }

    private struct Resp: Decodable {
        var utc_offset_seconds: Int?
        var current: Cur
        var hourly: Hourly
        var daily: Daily
        var minutely_15: Minutely?
    }
    private struct Cur: Decodable {
        var time: String
        var temperature_2m: Double
        var apparent_temperature: Double
        var relative_humidity_2m: Int
        var is_day: Int
        var weather_code: Int
        var wind_speed_10m: Double
        var wind_direction_10m: Int
    }
    private struct Hourly: Decodable {
        var time: [String]
        var temperature_2m: [Double?]
        var precipitation_probability: [Int?]
        var precipitation: [Double?]
        var weather_code: [Int?]
        var is_day: [Int?]
    }
    private struct Daily: Decodable {
        var time: [String]
        var weather_code: [Int?]
        var temperature_2m_max: [Double?]
        var temperature_2m_min: [Double?]
        var precipitation_probability_max: [Int?]
        var sunrise: [String?]
        var sunset: [String?]
        var uv_index_max: [Double?]
        var sunshine_duration: [Double?]?
        var precipitation_sum: [Double?]?
    }
    private struct Minutely: Decodable {
        var time: [String]
        var precipitation: [Double?]
    }
    private struct GeoResp: Decodable { var results: [GeoHit]? }
    private struct GeoHit: Decodable {
        var name: String
        var latitude: Double
        var longitude: Double
        var admin1: String?
        var country: String?
    }
}

enum Nws {
    /// Whether the place is in the US. Places outside it are never sent to the
    /// NWS at all. A searched city goes by its country. "My location" has none,
    /// and the search gives none for the US territories, so those go by the map.
    static func covers(_ p: Place) -> Bool {
        if let r = p.region.range(of: ", ", options: .backwards) { return p.region[r.upperBound...] == "United States" }
        let lat = p.lat, lon = p.lon
        func box(_ a: ClosedRange<Double>, _ b: ClosedRange<Double>) -> Bool { a.contains(lat) && b.contains(lon) }
        return inMainland(lat, lon)
            || box(51...72, -180 ... -141) || box(51...72, 172...180) || box(54.6...60.5, -141 ... -129.9) // Alaska
            || box(18...29, -179 ... -154) // Hawaii
            || box(17.5...18.8, -68.1 ... -64.4) // Puerto Rico and US Virgin Islands
            || box(13...21, 144...147) // Guam and Northern Marianas
            || box(-14.7 ... -11, -171.2 ... -168) // American Samoa
    }

    // The 48 states as "lat,lon" corners: close to the land borders, wide at sea (data/Nws.kt).
    private static let mainland: [(Double, Double)] = (
        "48.5,-125.2 48.5,-124.6 48.2,-123.7 48.3,-123.2 48.8,-123.3 49.05,-123.3 49.05,-95.2 49.45,-95.2 " +
        "49.4,-94.6 48.75,-94.5 48.6,-92.8 48.4,-92.0 48.1,-91.4 48.3,-90.8 48.05,-89.4 48.4,-88.6 47.0,-85.0 " +
        "46.55,-84.6 46.55,-84.1 46.2,-83.4 45.8,-83.3 45.3,-82.4 43.6,-82.1 43.0,-82.35 42.6,-82.45 " +
        "42.4,-82.85 42.3,-82.98 41.9,-83.0 41.6,-82.4 42.8,-78.95 43.1,-79.1 43.3,-79.1 43.6,-78.7 " +
        "43.6,-76.9 44.2,-76.5 45.05,-75.0 45.05,-71.55 45.35,-71.4 45.4,-70.95 45.6,-70.8 46.2,-70.4 " +
        "46.4,-70.1 46.7,-70.1 47.5,-69.3 47.4,-68.2 47.1,-67.7 45.75,-67.75 45.6,-67.4 44.8,-66.8 43.0,-68.0 " +
        "40.5,-69.0 35.0,-74.8 31.0,-79.6 27.0,-79.5 25.0,-79.8 24.0,-81.5 24.0,-83.5 25.8,-96.6 25.8,-97.6 " +
        "26.4,-99.2 27.5,-99.65 28.3,-100.4 29.7,-101.4 29.7,-102.5 28.9,-103.1 29.5,-104.5 31.7,-106.5 " +
        "31.7,-108.15 31.3,-108.15 31.3,-111.1 32.45,-114.8 32.5,-117.3 32.3,-118.5 33.5,-121.5 40.0,-125.5"
    ).split(separator: " ").map { let p = $0.split(separator: ","); return (Double(p[0])!, Double(p[1])!) }

    // Counts how often a line going east from the point crosses the outline.
    private static func inMainland(_ lat: Double, _ lon: Double) -> Bool {
        mainland.indices.filter { i in
            let (aLat, aLon) = mainland[i], (bLat, bLon) = mainland[(i + 1) % mainland.count]
            return (aLat > lat) != (bLat > lat) && lon < aLon + (lat - aLat) / (bLat - aLat) * (bLon - aLon)
        }.count % 2 == 1
    }

    /// Throws when the check fails.
    static func fetch(_ place: Place) async throws -> [Alert] {
        guard covers(place) else { return [] }
        let url = String(format: "https://api.weather.gov/alerts/active?status=actual&point=%.4f,%.4f", place.lat, place.lon)
        let data: Data
        do { data = try await Net.get(url, accept: "application/geo+json") }
        // Inside our outline but outside the US: the NWS answers 400 "out of bounds".
        catch let e as HttpError where e.code == 400 { return [] }
        let r = try JSONDecoder().decode(Resp.self, from: data)
        return r.features.map { f in
            let p = f.properties
            return Alert(id: p.id, event: p.event, headline: p.headline ?? p.event, severity: p.severity ?? "Unknown",
                         ends: p.ends ?? p.expires, description: p.description ?? "", number: number(p.parameters?.VTEC))
        }.sorted { severityRank($0.severity) < severityRank($1.severity) }
    }

    static func severityRank(_ s: String) -> Int { ["Extreme": 0, "Severe": 1, "Moderate": 2, "Minor": 3][s] ?? 4 }

    // "/O.CON.KOUN.WS.W.0012.261229T1200Z-261230T0000Z/": the office, the kind of
    // warning and its count this year stay the same in every update.
    private static func number(_ vtec: [String]?) -> String? {
        guard let p = vtec?.first?.split(separator: "."), p.count > 5 else { return nil }
        return p[2...5].joined(separator: ".")
    }

    private struct Resp: Decodable { var features: [Feature] = [] }
    private struct Feature: Decodable { var properties: Props }
    private struct Props: Decodable {
        var id: String
        var event: String
        var headline: String?
        var severity: String?
        var ends: String?
        var expires: String?
        var description: String?
        var parameters: Params?
    }
    private struct Params: Decodable { var VTEC: [String]? }
}

// The warnings already shown or sent, as "place|warning|severity". Kept per
// place, because the same warning can reach a second place later.

private func seenKey(_ p: Place, _ a: Alert, _ rank: Int) -> String { "\(p.id)|\(a.key)|\(rank)" }

/// The warnings not seen for this place yet, or that have become more severe since.
func unseen(_ seen: [String], _ p: Place, _ alerts: [Alert]) -> [Alert] {
    alerts.filter { a in !(0...Nws.severityRank(a.severity)).contains { seen.contains(seenKey(p, a, $0)) } }
}

/// `seen` after `alerts` came in for `p`. Forgets warnings that have ended and places not in `places`.
func seenAfter(_ seen: [String], _ places: [Place], _ p: Place, _ alerts: [Alert]) -> [String] {
    seen.filter { s in places.contains { $0.id != p.id && s.hasPrefix($0.id + "|") } } + alerts.map { seenKey(p, $0, Nws.severityRank($0.severity)) }
}

extension Array {
    subscript(safe i: Int) -> Element? { indices.contains(i) ? self[i] : nil }
}
