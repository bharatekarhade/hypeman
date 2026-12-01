import HypemanKit
import SwiftUI

/// The ✕ at the top of a sheet or full-screen view, so leaving it doesn't depend on knowing to swipe down. It dismisses
/// whatever presented it, unless given its own action.
struct CloseButton: View {
    var background: Color = Theme.surface
    var foreground: Color = Theme.ink
    /// Instead of dismissing, for a screen whose closing does more than that.
    var action: (() -> Void)?

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Button(action: close) {
            Label("Close", systemImage: "xmark")
                .labelStyle(.iconOnly)
                .font(.system(size: 15, weight: .bold))
                .frame(width: 44, height: 44)
                .background(background, in: .circle)
                .foregroundStyle(foreground)
        }
        .buttonStyle(.pressable)
    }

    private func close() {
        if let action {
            action()
        } else {
            dismiss()
        }
    }
}
