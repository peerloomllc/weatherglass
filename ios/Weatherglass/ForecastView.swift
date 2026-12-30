import SwiftUI

/// Sets the skin's look for everything below, and picks the first screen.
struct RootView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.colorScheme) var scheme
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        let look = Look.current(model.settings, dark: scheme == .dark, typeSize: typeSize)
        ZStack {
            LinearGradient(colors: [look.bgTop, look.bgBottom], startPoint: .top, endPoint: .bottom).ignoresSafeArea()
            if model.places.isEmpty { WelcomeView() } else { ForecastView() }
        }
        .environment(\.look, look)
        .preferredColorScheme(look.bgTop.isDark ? .dark : .light)
        .tint(look.accentText)
    }
}

struct WelcomeView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.look) var look
    @State private var picking = false

    var body: some View {
        GeometryReader { g in ScrollView { VStack(spacing: 18) {
            Spacer()
            WeatherIcon(code: 2, isDay: true, size: 120)
            T("Weatherglass", 30, .medium)
            T("Simple weather. No ads, no accounts, no tracking.", 15, color: look.subtle).multilineTextAlignment(.center)
            Spacer()
            TapButton { model.addCurrentLocation() } label: {
                T("Use my location", 16, .medium, color: look.onAccent).frame(maxWidth: .infinity).padding(14)
                    .background(look.accent, in: RoundedRectangle(cornerRadius: 14))
            }
            TapButton { picking = true } label: { T("Pick a city", 16, .medium).frame(maxWidth: .infinity).padding(14) }
        }
        .padding(24)
        .frame(minHeight: g.size.height) }.scrollBounceBehavior(.basedOnSize) }
        .sheet(isPresented: $picking) { PlacesSheet() }
    }
}

struct ForecastView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.look) var look
    @State private var showPlaces = false
    @State private var showSettings = false
    @State private var showMap = false
    @State private var about: String?? = nil

    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                HStack {
                    TapButton { showPlaces = true } label: {
                        HStack(spacing: 6) {
                            if model.place?.isCurrent == true { Image(systemName: "location.fill").foregroundStyle(look.text) }
                            T(model.place?.name ?? "", 20, .medium).lineLimit(1).multilineTextAlignment(.leading)
                            Image(systemName: "chevron.down").foregroundStyle(look.subtle).accessibilityHidden(true)
                        }
                    }
                    Spacer()
                    TapButton { showMap = true } label: {
                        Image(systemName: "map").font(.system(size: 20)).foregroundStyle(look.text).frame(width: 44, height: 44)
                    }.accessibilityLabel("Map")
                    TapButton { showSettings = true } label: {
                        Image(systemName: "slider.horizontal.3").font(.system(size: 20)).foregroundStyle(look.text).frame(width: 44, height: 44)
                    }.accessibilityLabel("Settings")
                }
                if let f = model.forecast {
                    if let age = oldAge(f) { T("Updated \(age)", 14, color: look.subtle) }
                    if f.alertsFailed == true { T("Could not check for warnings", 14, .medium) }
                    Now(f: f, s: model.settings, opens: model.opens)
                    ForEach(activeAlerts(f.alerts)) { AlertBanner(alert: $0) }
                    if model.problem != nil { T("Could not update. Showing the last forecast.", 13, color: look.subtle).multilineTextAlignment(.center) }
                    Hourly(f: f, s: model.settings)
                    Daily(f: f, s: model.settings)
                    Details(f: f, s: model.settings)
                    T("Weather data by Open-Meteo.com (CC BY 4.0)", 12, color: look.subtle).multilineTextAlignment(.center).padding(.top, 4)
                } else if let problem = model.problem {
                    let city = ("Search for a city", { showPlaces = true })
                    let again = ("Try again", { Task { await model.refresh(force: true) }; return () })
                    Group {
                        switch problem {
                        case .locationOff: Message("Location is off for Weatherglass.", ("Open settings", { openAppSettings() }), city)
                        case .noLocation: Message("Could not find your location.", again, city)
                        case .noForecast: Message("Could not load the forecast. Check your connection.", again)
                        }
                    }
                    .containerRelativeFrame(.vertical) { height, _ in height * 0.8 }
                } else {
                    ProgressView().padding(.top, 120)
                }
            }
            .padding(.horizontal, 20).padding(.bottom, 32)
        }
        // In a task of its own: SwiftUI cancels this one when the screen changes, as when a message goes away.
        .refreshable { await Task { await model.refresh(force: true) }.value }
        .sheet(isPresented: $showPlaces) { PlacesSheet() }
        .sheet(isPresented: $showMap) { if let f = model.forecast { MapSheet(place: f.place, settings: model.settings, utcOffset: f.utcOffsetSeconds).environment(\.look, look) } }
        .sheet(isPresented: $showSettings) { SettingsSheet(onAbout: { showSettings = false; DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { about = .some(nil) } }) }
        .sheet(isPresented: Binding(get: { about != nil }, set: { if !$0 { about = nil } })) {
            AboutSheet(openId: about ?? nil).environment(\.look, look)
        }
    }
}

private struct Now: View {
    @Environment(\.look) var look
    var f: Forecast
    var s: Settings
    var opens: Int
    var body: some View {
        VStack(spacing: 4) {
            if let c = nowWeather(f) {
                OpeningIcon(code: c.code, isDay: c.isDay, size: 120, playKey: opens, enabled: s.animate)
                // The number is centered; the degree sign hangs off its right side.
                Text("\(temp(c.tempC, s.tempUnit))").font(look.font(84, .light)).foregroundStyle(look.text)
                    .overlay(alignment: .topTrailing) { Text("°").font(look.font(84, .light)).foregroundStyle(look.text).offset(x: look.grown(84) * 0.4) }
                T(look.label(conditionLabel(c.code, isDay: c.isDay)), 18).multilineTextAlignment(.center)
                let line = [c.reading.map { "Feels like \(tempText($0.feelsC, s.tempUnit))" },
                            todayOf(f).map { "H\u{00A0}\(tempText($0.maxC, s.tempUnit))  L\u{00A0}\(tempText($0.minC, s.tempUnit))" }]
                T(line.compactMap { $0 }.joined(separator: "  ·  "), 14, color: look.subtle).multilineTextAlignment(.center)
            } else {
                T("This forecast is too old. Pull down to update.", 16).multilineTextAlignment(.center)
            }
        }
        .frame(maxWidth: .infinity).padding(.vertical, 8)
    }
}

private struct AlertBanner: View {
    @Environment(\.look) var look
    var alert: Alert
    @State private var open = false
    var body: some View {
        let severe = ["Extreme", "Severe"].contains(alert.severity)
        let fg = severe ? look.alertText : look.alertMildText
        TapButton { open.toggle() } label: {
            VStack(spacing: 8) {
                T(alert.event, 16, .semibold, color: fg).multilineTextAlignment(.center).frame(maxWidth: .infinity)
                T(alert.headline, 13, color: fg).multilineTextAlignment(.leading)
                if open { T(alert.description, 13, color: fg).multilineTextAlignment(.leading) }
            }
            .padding(14).frame(maxWidth: .infinity)
            .background(severe ? look.alert : look.alertMild, in: RoundedRectangle(cornerRadius: min(look.corner, 16)))
        }
        .buttonStyle(.plain)
        .accessibilityValue(open ? "Expanded" : "Collapsed")
    }
}

private struct Hourly: View {
    @Environment(\.look) var look
    var f: Forecast
    var s: Settings
    var body: some View {
        let now = dayString(placeNow(f.utcOffsetSeconds)) + "T" + String(format: "%02d", Calendar(identifier: .gregorian).dateComponents(in: TimeZone(identifier: "UTC")!, from: placeNow(f.utcOffsetSeconds)).hour ?? 0)
        let hours = f.hours.filter { String($0.time.prefix(13)) >= now }
        if !hours.isEmpty { CardBox {
            VStack(alignment: .leading, spacing: 12) {
                T(look.label("Next 48 hours"), 13, color: look.subtle)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 18) {
                        ForEach(Array(hours.enumerated()), id: \.offset) { i, h in
                            VStack(spacing: 6) {
                                T(i == 0 ? "Now" : hourLabel(h.time, use24h: s.use24h), 13, color: look.subtle)
                                WeatherIcon(code: h.code, isDay: h.isDay, size: 30)
                                T(tempText(h.tempC, s.tempUnit), 16, .medium)
                                T(h.rainChance >= 20 ? "\(h.rainChance)%" : " ", 12, color: look.accentText)
                            }
                        }
                    }
                }
            }
        } }
    }
}

private struct Daily: View {
    @Environment(\.look) var look
    var f: Forecast
    var s: Settings
    var body: some View {
        let today = placeNow(f.utcOffsetSeconds)
        let todayStr = dayString(today)
        let days = f.days.filter { $0.date >= todayStr }
        let lo = days.map { temp($0.minC, s.tempUnit) }.min() ?? 0
        let hi = days.map { temp($0.maxC, s.tempUnit) }.max() ?? 1
        CardBox {
            VStack(alignment: .leading, spacing: 12) {
                T(look.label("Next \(days.count) days"), 13, color: look.subtle)
                ForEach(days, id: \.date) { d in
                    // The columns grow with the phone's text size. When a day
                    // no longer fits on one line, it gets two or three.
                    let grow = look.grown(16) / 16
                    let name = T(dayLabel(d.date, today: today), 16).frame(width: 86 * grow, alignment: .leading).lineLimit(1)
                    let sky = HStack(spacing: 6) {
                        WeatherIcon(code: d.code, isDay: true, size: 28)
                        Group {
                            if d.rainChance >= 20 { T("\(d.rainChance)%", 12, color: look.accentText) }
                            else if d.sunHours >= 0.5 { T("☀" + sunHoursShort(d.sunHours), 12, color: look.subtle) }
                            else { T("", 12) }
                        }.frame(width: 44 * grow, alignment: .leading)
                    }
                    let temps = HStack(spacing: 6) {
                        T(tempText(d.minC, s.tempUnit), 15, color: look.subtle).frame(width: 38 * grow, alignment: .leading)
                        RangeBar(lo: lo, hi: hi, min: temp(d.minC, s.tempUnit), max: temp(d.maxC, s.tempUnit)).frame(minWidth: 24)
                        T(tempText(d.maxC, s.tempUnit), 15, .medium).frame(width: 40 * grow, alignment: .trailing)
                    }
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 6) { name; sky; temps }
                        VStack(alignment: .leading, spacing: 6) { HStack(spacing: 6) { name; Spacer(minLength: 0); sky }; temps }
                        VStack(alignment: .leading, spacing: 6) { name; sky; temps }
                    }
                }
            }
        }
    }
}

private struct RangeBar: View {
    @Environment(\.look) var look
    var lo, hi, min, max: Int
    var body: some View {
        GeometryReader { g in
            let span = CGFloat(Swift.max(hi - lo, 1))
            let w = g.size.width
            ZStack(alignment: .leading) {
                Capsule().fill(look.subtle.opacity(0.25))
                Capsule().fill(look.accent)
                    .frame(width: Swift.max(w * CGFloat(max - min) / span, 6))
                    .offset(x: w * CGFloat(min - lo) / span)
            }
        }
        .frame(height: 6)
    }
}

private struct Details: View {
    @Environment(\.look) var look
    var f: Forecast
    var s: Settings
    var body: some View {
        var cells: [(String, String)] = []
        if let c = nowWeather(f)?.reading { cells = [("Wind", "\(windText(c.windKmh, s.windUnit)) \(compass(c.windDir))"), ("Humidity", "\(c.humidity)%")] }
        if let d = todayOf(f) {
            cells.append(("UV index", "\(Int(d.uvMax.rounded())) \(uvWord(d.uvMax))"))
            if let mm = rainToday(f) { cells.append(("Rain today", rainText(mm, s.tempUnit))) }
            if !d.sunrise.isEmpty { cells.append(("Sunrise", clockLabel(d.sunrise, use24h: s.use24h))) }
            if !d.sunset.isEmpty { cells.append(("Sunset", clockLabel(d.sunset, use24h: s.use24h))) }
            if let a = parseLocal(d.sunrise), let b = parseLocal(d.sunset) {
                let m = Int(b.timeIntervalSince(a) / 60)
                cells += [("Sunshine", String(sunHoursShort(d.sunHours).dropLast()) + " hours"), ("Daylight", "\(m / 60) h \(m % 60) min")]
            }
        }
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 14), count: look.bigText ? 1 : 2), spacing: 14) {
            ForEach(cells, id: \.0) { k, v in
                CardBox {
                    VStack(alignment: .leading, spacing: 4) {
                        T(look.label(k), 13, color: look.subtle)
                        T(v, 18, .medium)
                    }
                }
            }
        }
    }
}

