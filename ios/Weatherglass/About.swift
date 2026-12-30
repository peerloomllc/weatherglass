import SwiftUI
import UIKit

// The About page, matching the Android app (ui/About.kt) without its
// donation parts, and the other PeerLoom apps.

/// No donations or Bitcoin links on iOS: App Review rejected 1.0.0 under
/// guideline 2.5.19 for the unused tip code (2026-12-08). The Android app keeps
/// them; git history has the iOS version (BtcSheet, DonationReminder).

private let email = "peerloomllc@proton.me"
private let issues = "https://github.com/peerloomllc/weatherglass/issues"
private let site = "https://peerloomllc.com/weatherglass/"

private let credits = [
    ("Open-Meteo", "CC BY 4.0", "Forecasts, 15-minute rain and city search"),
    ("US National Weather Service", "Public domain", "Severe weather alerts"),
    ("Natural Earth", "Public domain", "Coastlines, borders and city names on the map"),
    ("Blender", "GPL", "Used to make the skin art (not part of the app)"),
]

private func open(_ url: String) { if let u = URL(string: url) { UIApplication.shared.open(u) } }

struct AboutSheet: View {
    @Environment(\.look) var look
    @Environment(\.dismiss) var dismiss
    @State var openId: String?
    @State private var sharing = false

    var body: some View {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        NavigationStack {
            ScrollView {
                VStack(spacing: 10) {
                    VStack(spacing: 4) {
                        T("Weatherglass", 24, .medium)
                        T("Simple weather. No ads, no accounts, no tracking.", 14, color: look.subtle).multilineTextAlignment(.center)
                    }
                    .padding(.bottom, 6)
                    section("How it works", "how") {
                        T("Your phone asks Open-Meteo for the forecast and the US National Weather Service for alerts, directly. There is no Weatherglass server in between, no account and no tracking. Your location is only sent to them to get your forecast, and only roughly.", 14)
                    }
                    section("Share the app", "share") {
                        T("Know someone who wants a simple weather app with no ads, and widgets and skins they can make their own? Tell them about Weatherglass.", 14)
                        ShareLink(item: URL(string: site)!, message: Text("Check out Weatherglass - a simple weather app with widgets and skins, no ads or accounts.")) {
                            T("Share Weatherglass", 15, .medium).frame(maxWidth: .infinity).padding(12)
                                .background(look.buttonInCard, in: RoundedRectangle(cornerRadius: 12))
                        }
                        .simultaneousGesture(TapGesture().onEnded { tap() })
                    }
                    section("Contact", "contact") {
                        T("Questions, ideas or something not working? Write to us.", 14)
                        let row = look.bigText ? AnyLayout(VStackLayout(spacing: 10)) : AnyLayout(HStackLayout(spacing: 10))
                        row {
                            PillButton("Email us") { open("mailto:\(email)?subject=%5BWeatherglass%5D%20Feedback") }
                            PillButton("Report a problem") { open(issues) }
                        }
                    }
                    section("Credits", "credits") {
                        T("Weatherglass is built on these, used under their licenses.", 14)
                        ForEach(credits, id: \.0) { name, licence, use in
                            VStack(alignment: .leading, spacing: 2) {
                                T("\(name)  ·  \(licence)", 14, .medium)
                                T(use, 13, color: look.subtle)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                    T("© PeerLoom LLC", 12, color: look.subtle).padding(.top, 8)
                    T("v\(version)", 12, color: look.subtle)
                }
                .padding(20)
            }
            .background(look.bgTop)
            .toolbar { ToolbarItem(placement: .confirmationAction) { TapButton { dismiss() } label: { Text("Done") } } }
        }
    }

    @ViewBuilder
    private func section<C: View>(_ title: String, _ id: String, @ViewBuilder content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            TapButton { withAnimation { openId = openId == id ? nil : id } } label: {
                HStack {
                    T(look.label(title), 15, .medium)
                    Spacer()
                    T(openId == id ? "−" : "+", 20, color: look.subtle).accessibilityHidden(true)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityValue(openId == id ? "Expanded" : "Collapsed")
            if openId == id { content() }
        }
        .padding(.horizontal, 16).padding(.vertical, 14)
        .background(look.card, in: RoundedRectangle(cornerRadius: min(look.corner, 16)))
    }
}

struct PillButton: View {
    @Environment(\.look) var look
    var title: String
    var primary = false
    var fill: Color?
    var action: () -> Void
    init(_ title: String, primary: Bool = false, fill: Color? = nil, action: @escaping () -> Void) {
        self.title = title; self.primary = primary; self.fill = fill; self.action = action
    }
    var body: some View {
        TapButton(action: action) {
            T(title, 15, .medium, color: primary ? look.onAccent : look.text).frame(maxWidth: .infinity).padding(12)
                .background(primary ? look.accent : fill ?? look.buttonInCard, in: RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }
}
