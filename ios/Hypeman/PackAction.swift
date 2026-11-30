import HypemanKit
import SwiftUI

/// Where the user stands with a pack in the store.
enum PackState: Hashable {
    case available, downloading, using, unavailable, buying
    /// Not owned; the price in the user's storefront.
    case forSale(String)
}

/// A pack's main button, on its card and on its sheet: Use, Buy, or where it's at.
struct PackAction: View {
    let title: String
    let state: PackState
    let use: () -> Void
    let buy: () -> Void

    var body: some View {
        switch state {
        case .available:
            Button(action: use) {
                Text("USE")
                    .font(Theme.display(20, relativeTo: .headline))
                    .kerning(1.2)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .background(Theme.accent, in: RoundedRectangle(cornerRadius: 12))
                    .foregroundStyle(Theme.onAccent)
            }
            .buttonStyle(.pressable)
            .accessibilityLabel("Use \(title)")
        case .downloading:
            HStack(spacing: 10) {
                ProgressView()
                Text("DOWNLOADING")
                    .font(Theme.display(20, relativeTo: .headline))
                    .kerning(1.2)
            }
            .frame(maxWidth: .infinity, minHeight: 48)
            .foregroundStyle(Theme.muted)
        case .using:
            UsingBadge()
        case .forSale(let price):
            Button(action: buy) {
                Text("BUY · \(price)")
                    .font(Theme.display(20, relativeTo: .headline))
                    .kerning(1.2)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(Theme.ink, lineWidth: 1.5))
            }
            .buttonStyle(.pressable)
            .accessibilityLabel("Buy \(title) for \(price)")
        case .buying:
            ProgressView()
                .frame(maxWidth: .infinity, minHeight: 48)
        case .unavailable:
            Text("COMING SOON")
                .font(Theme.display(20, relativeTo: .headline))
                .kerning(1.2)
                .frame(maxWidth: .infinity, minHeight: 48)
                .foregroundStyle(Theme.muted)
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(Theme.line))
        }
    }
}

/// The pack in use: its checkmark bounces once when it arrives.
private struct UsingBadge: View {
    @State private var arrived = false

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "checkmark")
                .symbolEffect(.bounce, value: arrived)
            Text("USING")
        }
        .font(Theme.display(20, relativeTo: .headline))
        .kerning(1.2)
        .frame(maxWidth: .infinity, minHeight: 48)
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Theme.line))
        .accessibilityElement(children: .combine)
        .onAppear { arrived = true }
    }
}
