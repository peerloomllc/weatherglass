import SwiftUI

struct PlacesSheet: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.look) var look
    @Environment(\.dismiss) var dismiss
    @State private var query = ""

    var body: some View {
        NavigationStack {
            List {
                if query.isEmpty {
                    Section {
                        ForEach(Array(model.places.enumerated()), id: \.element.id) { i, p in
                            TapButton { model.select(i); dismiss() } label: {
                                HStack {
                                    if p.isCurrent { Image(systemName: "location.fill") }
                                    VStack(alignment: .leading) {
                                        T(p.name, 16, i == model.selected ? .semibold : .regular)
                                        if !p.region.isEmpty { T(p.region, 13, color: look.subtle) }
                                    }
                                }
                            }
                            .accessibilityAddTraits(i == model.selected ? .isSelected : [])
                        }
                        .onDelete { tap(); $0.forEach { model.remove($0) } }
                    }
                    .listRowBackground(look.card)
                    if !model.places.contains(where: { $0.isCurrent }) {
                        TapButton { model.addCurrentLocation(); dismiss() } label: { Label("Use my location", systemImage: "location") }
                            .listRowBackground(look.card)
                    }
                } else if model.searchFailed {
                    Message("Could not search. Check your connection.", ("Try again", { model.search(query) }))
                        .padding(.vertical, 24).listRowBackground(Color.clear).listRowSeparator(.hidden)
                } else {
                    ForEach(model.results, id: \.id) { p in
                        TapButton { model.add(p); query = ""; dismiss() } label: {
                            VStack(alignment: .leading) {
                                T(p.name, 16)
                                T(p.region, 13, color: look.subtle)
                            }
                        }
                    }
                    .listRowBackground(look.card)
                }
            }
            .scrollContentBackground(.hidden)
            .background(look.bgTop)
            .searchable(text: $query, prompt: "Search for a city")
            .onChange(of: query) { _, q in model.search(q) }
            .navigationTitle(look.label("Places"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { TapButton { dismiss() } label: { Text("Done") } } }
        }
    }
}

struct SettingsSheet: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.look) var look
    @Environment(\.dismiss) var dismiss
    @Environment(\.colorScheme) var scheme
    @State private var openGroup: String?
    var onAbout: () -> Void = {}

    var body: some View {
        let s = model.settings
        NavigationStack {
            List {
                Section {
                    Toggle("New skin every day", isOn: Binding(get: { s.skin == Skins.daily }, set: { on in
                        var n = s; n.skin = on ? Skins.daily : Skins.byId(s.skin).id; model.update(n)
                    })).tint(look.accent)
                    ForEach(Skins.groups, id: \.0) { name, skins in
                        DisclosureGroup(isExpanded: Binding(get: { openGroup == name }, set: { tap(); openGroup = $0 ? name : nil })) {
                            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: look.bigText ? 1 : 2), spacing: 12) {
                                ForEach(skins) { skin in SkinCard(skin: skin, picked: skin.id == Skins.byId(s.skin).id, dark: scheme == .dark) {
                                    var n = s; n.skin = skin.id; model.update(n)
                                } }
                            }
                            .padding(.vertical, 6)
                        } label: {
                            HStack { T(look.label(name), 15); Spacer(); T("\(skins.count)", 13, color: look.subtle) }
                        }
                    }
                } header: { note(look.label(s.skin == Skins.daily ? "Skin · Daily: \(Skins.byId(s.skin).name)" : "Skin")) } footer: {
                    note("New skin every day picks a different one each day, for the app and the widgets. Picking a skin turns it off.")
                }
                .listRowBackground(look.card)
                Section {
                    Toggle("Opening animation", isOn: Binding(get: { s.animate }, set: { var n = s; n.animate = $0; model.update(n) })).tint(look.accent)
                } footer: {
                    note("Plays once when the app opens, in the skin's own style. Stays off when Reduce Motion is on.")
                }
                .listRowBackground(look.card)
                Section {
                    Picker("Temperature", selection: Binding(get: { s.tempUnit }, set: { var n = s; n.tempUnit = $0; model.update(n) }).withTap) {
                        Text("°F").tag(TempUnit.F); Text("°C").tag(TempUnit.C)
                    }
                    Picker("Wind", selection: Binding(get: { s.windUnit }, set: { var n = s; n.windUnit = $0; model.update(n) }).withTap) {
                        ForEach(WindUnit.allCases, id: \.self) { Text($0.label).tag($0) }
                    }
                    Picker("Clock", selection: Binding(get: { s.use24h }, set: { var n = s; n.use24h = $0; model.update(n) }).withTap) {
                        Text("12 hour").tag(false); Text("24 hour").tag(true)
                    }
                } header: { note(look.label("Units")) }
                .listRowBackground(look.card)
                Section {
                    Toggle("Severe weather (US)", isOn: Binding(get: { s.alerts }, set: { var n = s; n.alerts = $0; model.update(n) })).tint(look.accent)
                    Toggle("Freeze tonight", isOn: Binding(get: { s.freezeAlert }, set: { var n = s; n.freezeAlert = $0; model.update(n) })).tint(look.accent)
                    if s.freezeAlert {
                        Picker("Alert when the low reaches", selection: Binding(get: { s.freezeAtC }, set: { var n = s; n.freezeAtC = $0; model.update(n) }).withTap) {
                            Text(s.tempUnit == .F ? "32°F" : "0°C").tag(0.0)
                            Text(s.tempUnit == .F ? "36°F (frost)" : "2°C (frost)").tag(2.0)
                        }
                    }
                } header: { note(look.label("Alerts")) } footer: {
                    note("Severe weather: official warnings from the US National Weather Service for all your saved places in the US, at the top of the screen and as a notification. This does not replace your phone's emergency alerts. “My location” is where you last opened the app. Freeze tonight: one note in the evening when tonight's low will reach the temperature you pick. iOS decides when Weatherglass can check in the background, about once an hour or less often, so notifications can come late.")
                }
                .listRowBackground(look.card)
                Section {
                    TapButton(action: onAbout) { HStack { T(look.label("About Weatherglass"), 15, .medium); Spacer(); Image(systemName: "chevron.right").foregroundStyle(look.subtle) } }
                }
                .listRowBackground(look.card)
                Section {
                    T("Weather data by Open-Meteo.com (CC BY 4.0). Alerts from the US National Weather Service.", 12, color: look.subtle)
                }
                .listRowBackground(Color.clear)
            }
            .scrollContentBackground(.hidden)
            .background(look.bgTop)
            .font(look.font(16))
            .foregroundStyle(look.text)
            .navigationTitle(look.label("Settings"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { TapButton { dismiss() } label: { Text("Done") } } }
            .onAppear { openGroup = Skins.groups.first { $0.1.contains { $0.id == Skins.byId(s.skin).id } }?.0 }
        }
    }

    /// The small text above and below a group of settings.
    private func note(_ s: String) -> some View { Text(s).foregroundStyle(look.subtle) }
}

private struct SkinCard: View {
    @Environment(\.look) var outer
    var skin: Skin
    var picked: Bool
    var dark: Bool
    var onPick: () -> Void
    var body: some View {
        let p = skin.palette(dark: dark)
        let look = Look(skin: skin, p: p, typeSize: outer.typeSize)
        TapButton(action: onPick) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    WeatherIcon(code: 2, isDay: true, size: 32)
                    Text("72°").font(look.font(24, .light)).foregroundStyle(look.text)
                }
                Text(look.label(skin.name)).font(look.font(14, .medium)).foregroundStyle(look.text).lineLimit(look.bigText ? nil : 1).multilineTextAlignment(.leading)
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(12)
            .background(look.bgTop, in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(picked ? look.accent : look.subtle.opacity(0.4), lineWidth: picked ? 3 : 1))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(picked ? .isSelected : [])
        .environment(\.look, look)
    }
}
