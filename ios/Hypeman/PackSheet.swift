import HypemanKit
import OSLog
import SwiftUI

/// A pack's page in the store: its four moments with a still and the line for each, the START clip to watch (every clip
/// on a free pack), and the same Use or Buy button as its card. Opening it isn't a download.
struct PackSheet: View {
    let pack: CatalogPack
    let state: PackState
    let use: () -> Void
    let buy: () -> Void
    @Binding var failure: String?

    @State private var preview: [PreviewClip] = []
    @State private var selected = ClipRole.start
    @State private var player = PreviewPlayer()
    @State private var loadFailed = false

    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "PackSheet")

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(pack.title.uppercased())
                        .font(Theme.display(36))
                        .accessibilityAddTraits(.isHeader)
                    Text(pack.description)
                        .font(Theme.text(15, relativeTo: .subheadline))
                        .foregroundStyle(Theme.muted)
                    if pack.isExplicit {
                        Text("EXPLICIT LANGUAGE")
                            .font(Theme.text(12, weight: .bold, relativeTo: .caption))
                            .kerning(1.2)
                            .foregroundStyle(Theme.muted)
                    }
                }
                PreviewStage(role: selected, caption: caption(for: selected), clip: clip(for: selected), player: player)
                if loadFailed {
                    Text("Couldn’t load the preview. The lines below are still the pack’s.")
                        .font(Theme.text(13, relativeTo: .footnote))
                        .foregroundStyle(Theme.muted)
                }
                ForEach(ClipRole.allCases, id: \.self) { role in
                    PackMomentRow(role: role, caption: caption(for: role), clip: clip(for: role),
                                  isSelected: role == selected) {
                        choose(role)
                    }
                }
                PackAction(title: pack.title, state: state, use: use, buy: buy)
                    .transition(.opacity)
                    .id(state)
                    .padding(.top, 4)
            }
            .padding(EdgeInsets(top: 24, leading: 20, bottom: 24, trailing: 20))
            .animation(Motion.snappy, value: state)
        }
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
        .presentationDragIndicator(.visible)
        .task { await load() }
        .onDisappear { player.stop() }
        .sensoryFeedback(.success, trigger: state) { old, new in old == .downloading && new == .using }
        .alert("Something went wrong", isPresented: Binding(get: { failure != nil }, set: { if !$0 { failure = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(failure ?? "")
        }
    }

    /// Shows the moment on the stage, and plays it straight away when it can be watched.
    private func choose(_ role: ClipRole) {
        player.stop()
        selected = role
        if let url = clip(for: role)?.videoUrl {
            player.play(role, from: url)
        }
    }

    private func clip(for role: ClipRole) -> PreviewClip? {
        preview.first { $0.role == role }
    }

    /// The catalog already has every line, so the rows show them before the preview arrives.
    private func caption(for role: ClipRole) -> String {
        clip(for: role)?.caption ?? pack.clips.first { $0.role == role }?.caption ?? ""
    }

    private func load() async {
        do {
            preview = try await HypemanAPI.shared.preview(of: pack.id)
            loadFailed = false
        } catch {
            log.error("Could not load the preview of \(pack.slug): \(error)")
            loadFailed = true
        }
    }
}
