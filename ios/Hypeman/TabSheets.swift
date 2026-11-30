import Foundation
import Observation
import SwiftUI

/// The sheet up on the Packs or Me tab, if any. A tapped reminder starts DO IT on Goals, and a sheet left open on
/// another tab would block it, so the tabs close it first and Goals starts the goal once it has gone.
@MainActor
@Observable
final class TabSheets {
    /// True while one is up. Setting it to false closes it.
    var open = false
    /// The goal to start once the sheet has finished closing.
    var pendingStart: UUID?
    /// The goal Goals should start now.
    var startRequest: UUID?

    /// A tapped reminder for `goalID`.
    func start(_ goalID: UUID) {
        if open {
            pendingStart = goalID
            open = false
        } else {
            startRequest = goalID
        }
    }

    fileprivate func closed() {
        guard let goalID = pendingStart else { return }
        pendingStart = nil
        startRequest = goalID
    }
}

extension View {
    /// A sheet on the Packs or Me tab: the tabs know it's up and can close it.
    func tabSheet<Sheet: View>(isPresented: Binding<Bool>, onDismiss: @escaping () -> Void = {},
                               @ViewBuilder content: @escaping () -> Sheet) -> some View {
        modifier(TabSheet(isPresented: isPresented, onDismiss: onDismiss, sheet: content))
    }

    /// The same for a sheet about one item: it's up while the item is set, and gets the item itself.
    func tabSheet<Item: Identifiable, Sheet: View>(item: Binding<Item?>, onDismiss: @escaping () -> Void = {},
                                                   @ViewBuilder content: @escaping (Item) -> Sheet) -> some View {
        modifier(TabItemSheet(item: item, onDismiss: onDismiss, sheet: content))
    }
}

private struct TabSheet<Sheet: View>: ViewModifier {
    @Environment(TabSheets.self) private var sheets
    @Binding var isPresented: Bool
    let onDismiss: () -> Void
    let sheet: () -> Sheet

    func body(content: Content) -> some View {
        content
            .sheet(isPresented: $isPresented, onDismiss: {
                onDismiss()
                sheets.closed()
            }, content: sheet)
            .onChange(of: isPresented) { _, open in sheets.open = open }
            .onChange(of: sheets.open) { _, open in
                if !open { isPresented = false }
            }
    }
}

private struct TabItemSheet<Item: Identifiable, Sheet: View>: ViewModifier {
    @Environment(TabSheets.self) private var sheets
    @Binding var item: Item?
    let onDismiss: () -> Void
    let sheet: (Item) -> Sheet

    func body(content: Content) -> some View {
        content
            .sheet(item: $item, onDismiss: {
                onDismiss()
                sheets.closed()
            }, content: sheet)
            .onChange(of: item != nil) { _, open in sheets.open = open }
            .onChange(of: sheets.open) { _, open in
                if !open { item = nil }
            }
    }
}
