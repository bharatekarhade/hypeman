import SwiftUI

extension View {
    /// Runs `action` when the empty space of this view is tapped: the gaps between and around its content, never the
    /// content itself, so a tap on a field or button still reaches it. Used to put the keyboard away.
    func onBlankTap(perform action: @escaping () -> Void) -> some View {
        background {
            Color.clear
                .contentShape(.rect)
                .onTapGesture(perform: action)
                .accessibilityHidden(true)
        }
    }
}
