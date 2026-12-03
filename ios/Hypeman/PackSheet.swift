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
    /// Blocks the maker (asked here first); nil for Hypeman's own packs.
    var block: (() -> Void)?
    @Binding var failure: String?

    @State private var preview: [PreviewClip] = []
    @State private var selected = ClipRole.start
    @State private var player = PreviewPlayer()
    @State private var status = PreviewStatus.loading
    @State private var reporting = false
    @State private var confirmBlock = false

    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "PackSheet")

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(alignment: .top) {
                        Text(pack.title.uppercased())
                            .font(Theme.display(36))
                            .accessibilityAddTraits(.isHeader)
                        Spacer(minLength: 12)
                        if !pack.isFeatured {
                            Menu {
                                Button("Report pack", systemImage: "flag") { reporting = true }
                                if block != nil {
                                    Button("Block \(pack.ownerName ?? "them")", systemImage: "hand.raised", role: .destructive) {
                                        confirmBlock = true
                                    }
                                }
                            } label: {
                                Label("More", systemImage: "ellipsis")
                                    .labelStyle(.iconOnly)
                                    .font(.system(size: 15, weight: .bold))
                                    .frame(width: 44, height: 44)
                                    .background(Theme.surface, in: .circle)
                                    .foregroundStyle(Theme.ink)
                            }
                        }
                        CloseButton()
                    }
                    if !pack.isFeatured {
                        Text("by \(pack.ownerName ?? "someone") · Community")
                            .font(Theme.text(14, weight: .semibold, relativeTo: .subheadline))
                    }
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
                PreviewStage(role: selected, caption: caption(for: selected), clip: clip(for: selected), player: player,
                             status: status, retry: retry)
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
        .sheet(isPresented: $reporting) { ReportSheet(pack: pack) }
        .confirmationDialog("Block \(pack.ownerName ?? "them")?", isPresented: $confirmBlock, titleVisibility: .visible) {
            Button("Block", role: .destructive) { block?() }
        } message: {
            Text("None of their packs will show for you. You can unblock them in Me.")
        }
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
        status = .loading
        do {
            preview = try await HypemanAPI.shared.preview(of: pack.id)
            status = .loaded
        } catch {
            log.error("Could not load the preview of \(pack.slug): \(error)")
            status = .failed
        }
    }

    private func retry() {
        Task { await load() }
    }
}
