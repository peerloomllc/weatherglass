import SwiftUI
import UIKit

// Every tap in the app gives the same light feedback. The phone leaves it
// out when System Haptics is off. Switches have their own from iOS.

@MainActor func tap() { UIImpactFeedbackGenerator(style: .light).impactOccurred() }

struct TapButton<Label: View>: View {
    var action: () -> Void
    @ViewBuilder var label: Label
    var body: some View { Button { tap(); action() } label: { label } }
}

extension Binding {
    /// For pickers: feedback when another option is picked.
    @MainActor var withTap: Binding<Value> { Binding(get: { wrappedValue }, set: { tap(); wrappedValue = $0 }) }
}
