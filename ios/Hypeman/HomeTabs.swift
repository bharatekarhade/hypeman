import HypemanKit
import SwiftUI

/// The three tabs (decision 5): Goals, the day; Packs, the store; Me, the account and settings.
struct HomeTabs: View {
    @State private var tab = HomeTabs.firstTab

    var body: some View {
        TabView(selection: $tab) {
            GoalsView()
                .tabBarStyle()
                .tabItem { Label("Goals", systemImage: "checklist") }
                .tag(Tab.goals)
            PacksView()
                .tabBarStyle()
                .tabItem { Label("Packs", systemImage: "megaphone.fill") }
                .tag(Tab.packs)
            MeView()
                .tabBarStyle()
                .tabItem { Label("Me", systemImage: "person.fill") }
                .tag(Tab.me)
        }
        .tint(Theme.selection)
    }

    enum Tab: String {
        case goals, packs, me
    }

    /// Goals. A debug build can open on another tab with the launch argument `-tab packs` or `-tab me`, for screenshots.
    private static var firstTab: Tab {
        #if DEBUG
        UserDefaults.standard.string(forKey: "tab").flatMap(Tab.init(rawValue:)) ?? .goals
        #else
        .goals
        #endif
    }
}

private extension View {
    /// The bar on the app's own ground, not the system's translucent grey. It's set per tab; on the TabView it's ignored.
    func tabBarStyle() -> some View {
        toolbarBackground(Theme.background, for: .tabBar)
            .toolbarBackground(.visible, for: .tabBar)
    }
}
