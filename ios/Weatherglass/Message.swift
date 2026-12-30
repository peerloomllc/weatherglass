import SwiftUI
import UIKit

/// A centered message, with the buttons that help. The first one stands out.
struct Message: View {
    @Environment(\.look) var look
    var text: String
    var buttons: [(String, () -> Void)]
    init(_ text: String, _ buttons: (String, () -> Void)...) { self.text = text; self.buttons = buttons }

    var body: some View {
        VStack(spacing: 12) {
            T(text, 16).multilineTextAlignment(.center).padding(.bottom, 8)
            ForEach(buttons.indices, id: \.self) { i in
                PillButton(look.label(buttons[i].0), primary: i == 0, fill: look.card, action: buttons[i].1)
            }
        }
        .frame(maxWidth: .infinity)
    }
}

/// The phone's own page for this app, with its permissions.
@MainActor func openAppSettings() {
    if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) }
}
