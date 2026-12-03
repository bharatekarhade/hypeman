import HypemanKit
import OSLog
import StoreKit
import SwiftUI

/// The Packs tab: voices made to yell at you, free or bought one at a time.
struct PacksView: View {
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("PACKS")
                        .font(Theme.display(46))
                        .accessibilityAddTraits(.isHeader)
                    Text("Voices made to yell at you.")
                        .font(Theme.text(14, relativeTo: .subheadline))
                        .foregroundStyle(Theme.muted)
                }
                .padding(.bottom, 8)
                PackStore()
            }
            .padding(EdgeInsets(top: 8, leading: 20, bottom: 24, trailing: 20))
        }
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
    }
}

/// The pack store. Anyone can browse it; downloading a paid pack, buying one or restoring purchases asks for sign-in
/// first and carries on once it's done. Packs download into the voice library; paid ones are bought one at a time.
struct PackStore: View {
    @State private var store = Store.shared
    @State private var account = Account.shared
    @State private var voices = Voices.shared
    @State private var phase = Phase.loading
    @State private var installing: UUID?
    @State private var buying: String?
    @State private var failure: String?
    @State private var showSignIn = false
    @State private var afterSignIn: StoreAction?
    /// The pack whose sheet is open, to look inside before using or buying it.
    @State private var opened: CatalogPack?
    /// A community pack being reported, or its maker being blocked (asked first).
    @State private var reporting: CatalogPack?
    @State private var blocking: CatalogPack?

    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "PackStore")

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            switch phase {
            case .loading:
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 120)
            case .failed(let message):
                VStack(spacing: 12) {
                    Text(message)
                        .font(Theme.text(15, relativeTo: .subheadline))
                        .foregroundStyle(Theme.muted)
                        .multilineTextAlignment(.center)
                    Button("Try again") { Task { await load() } }
                        .font(Theme.text(15, weight: .bold, relativeTo: .subheadline))
                        .foregroundStyle(Theme.ink)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .overlay(Capsule().stroke(Theme.line))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
            case .loaded(let packs) where store.shelf(packs).isEmpty:
                Text("No packs in the store yet. Check back soon.")
                    .font(Theme.text(15, relativeTo: .subheadline))
                    .foregroundStyle(Theme.muted)
                    .frame(maxWidth: .infinity, minHeight: 120)
            case .loaded(let packs):
                let shelf = store.shelf(packs)
                let featured = shelf.filter(\.isFeatured)
                let community = shelf.filter { !$0.isFeatured }
                if !featured.isEmpty {
                    SectionLabel("FEATURED")
                    ForEach(featured) { pack in card(for: pack) }
                }
                if !community.isEmpty {
                    SectionLabel("COMMUNITY")
                        .padding(.top, 12)
                    ForEach(community) { pack in card(for: pack) }
                }
            }
            Button("Restore purchases", action: restore)
                .font(Theme.text(15, weight: .bold, relativeTo: .subheadline))
                .foregroundStyle(Theme.muted)
                .frame(maxWidth: .infinity, minHeight: 44)
                .disabled(buying != nil)
                // On its own view, so it doesn't clash with the store's other sheets.
                .tabSheet(item: $reporting) { pack in ReportSheet(pack: pack) }
        }
        .task { await load() }
        .task(id: account.isSignedIn) { await store.refreshEntitlements() }
        .onChange(of: account.isSignedIn) { _, signedIn in
            if signedIn && showSignIn {
                showSignIn = false
            }
        }
        .tabSheet(isPresented: $showSignIn, onDismiss: resumeAfterSignIn) { AccountSheet() }
        .confirmationDialog("Block \(blocking?.ownerName ?? "them")?", isPresented: Binding(get: { blocking != nil }, set: { if !$0 { blocking = nil } }),
                            titleVisibility: .visible, presenting: blocking) { pack in
            Button("Block", role: .destructive) { block(pack) }
        } message: { _ in
            Text("None of their packs will show for you. You can unblock them in Me.")
        }
        .tabSheet(item: $opened, onDismiss: packClosed) { pack in
            PackSheet(pack: pack, state: state(of: pack), use: { install(pack) }, buy: { buy(pack) },
                      block: pack.isFeatured ? nil : { blockFromSheet(pack) }, failure: $failure)
        }
        .alert("Something went wrong", isPresented: Binding(get: { failure != nil }, set: { if !$0 { failure = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(failure ?? "")
        }
    }

    private func state(of pack: CatalogPack) -> PackState {
        if installing == pack.id { return .downloading }
        if voices.defaultID == MotivatorLibrary.packID(pack.id) { return .using }
        if store.owns(pack) { return .available }
        guard let productID = pack.productId, let product = store.products[productID] else { return .unavailable }
        return buying == productID ? .buying : .forSale(product.displayPrice)
    }

    private func load() async {
        phase = .loading
        do {
            let packs = try await Community.shared.catalog()
            phase = .loaded(packs)
            await dropTakenDown()
            await store.loadProducts(for: packs)
            await updateEdited(store.shelf(packs))
        } catch {
            log.error("Could not load the catalog: \(error)")
            phase = .failed("Couldn’t reach the store. Check your connection.")
        }
    }

    /// Packs on this phone that were taken down for breaking the rules are deleted from it; a voice that used one falls
    /// back to the default. A failure leaves them for the next visit.
    private func dropTakenDown() async {
        do {
            if try await Community.shared.dropTakenDown() > 0 {
                voices.refresh()
            }
        } catch {
            log.error("Could not check for taken-down packs: \(error)")
        }
    }

    private func card(for pack: CatalogPack) -> PackCard {
        PackCard(
            title: pack.title,
            description: pack.description,
            line: pack.clips.first { $0.role == .start }?.caption,
            isExplicit: pack.isExplicit,
            ownerName: pack.isFeatured ? nil : pack.ownerName ?? "someone",
            state: state(of: pack),
            use: { install(pack) },
            buy: { buy(pack) },
            open: { open(pack) },
            report: { reporting = pack },
            block: { askToBlock(pack) }
        )
    }

    /// Blocking needs an account: signed out, sign-in comes first, then the question again.
    private func askToBlock(_ pack: CatalogPack) {
        guard signedIn(or: .block(pack)) else { return }
        blocking = pack
    }

    /// Asked in the pack's sheet already: the sheet closes and the block goes through (after sign-in if needed).
    private func blockFromSheet(_ pack: CatalogPack) {
        guard signedIn(or: .block(pack)) else { return }
        opened = nil
        block(pack)
    }

    private func block(_ pack: CatalogPack) {
        Task {
            do {
                try await Community.shared.block(pack)
                await load()
            } catch {
                log.error("Could not block the maker of \(pack.slug): \(error)")
                failure = (error as? APIError)?.message ?? "Couldn’t block them. Please try again."
            }
        }
    }

    /// Packs on this phone that were edited since they were downloaded come down again, quietly. A paid one needs
    /// sign-in; a failure keeps the old copy, and the next visit tries again.
    private func updateEdited(_ packs: [CatalogPack]) async {
        for pack in voices.outdated(packs) where pack.isFree || account.isSignedIn {
            do {
                let media = try await store.media(for: pack, update: true)
                try await voices.update(pack, media: media)
                log.info("Updated \(pack.slug) to version \(pack.version)")
            } catch {
                log.error("Could not update \(pack.slug): \(error)")
            }
        }
    }

    /// Downloads the pack if it isn't on the phone yet, then makes it the default voice.
    private func install(_ pack: CatalogPack) {
        guard installing == nil else { return }
        if voices.hasPack(pack.id) {
            voices.use(MotivatorLibrary.packID(pack.id))
            return
        }
        // Free packs install signed out; a paid one asks for sign-in first.
        guard pack.isFree || signedIn(or: .install(pack)) else { return }
        installing = pack.id
        Task {
            defer { installing = nil }
            do {
                let media = try await store.media(for: pack)
                try await voices.install(pack, media: media)
            } catch {
                log.error("Could not install \(pack.slug): \(error)")
                failure = (error as? APIError)?.message ?? "The download didn’t finish. Your current voice is still on."
            }
        }
    }

    private func open(_ pack: CatalogPack) {
        opened = pack
    }

    /// A pack sheet that closed to make way for sign-in hands over to it now.
    private func packClosed() {
        if afterSignIn != nil && !account.isSignedIn {
            showSignIn = true
        }
    }

    private func buy(_ pack: CatalogPack) {
        if let product = pack.productId.flatMap({ store.products[$0] }) {
            buy(product)
        }
    }

    private func buy(_ product: Product) {
        guard buying == nil, signedIn(or: .buy(product)) else { return }
        buying = product.id
        Task {
            defer { buying = nil }
            do {
                _ = try await store.buy(product)
            } catch {
                log.error("Could not buy \(product.id): \(error)")
                failure = (error as? APIError)?.message ?? "The purchase didn’t go through. You weren’t charged twice; try again."
            }
        }
    }

    private func restore() {
        guard signedIn(or: .restore) else { return }
        buying = "restore"
        Task {
            defer { buying = nil }
            do {
                try await store.restore()
            } catch StoreKitError.userCancelled {
                // Cancelled the App Store sign-in.
            } catch {
                log.error("Could not restore purchases: \(error)")
                failure = (error as? APIError)?.message ?? "Couldn’t restore your purchases. Please try again."
            }
        }
    }

    /// True when signed in. Otherwise asks for sign-in, and `action` runs once the sign-in sheet closes signed in.
    private func signedIn(or action: StoreAction) -> Bool {
        if account.isSignedIn { return true }
        afterSignIn = action
        // One sheet at a time: an open pack sheet closes first, and packClosed() opens sign-in.
        if opened != nil {
            opened = nil
        } else {
            showSignIn = true
        }
        return false
    }

    private func resumeAfterSignIn() {
        guard let action = afterSignIn else { return }
        afterSignIn = nil
        guard account.isSignedIn else { return }
        switch action {
        case .install(let pack): install(pack)
        case .buy(let product): buy(product)
        case .restore: restore()
        case .block(let pack): blocking = pack
        }
    }

    /// What was tapped before sign-in, to carry on with after it.
    private enum StoreAction {
        case install(CatalogPack)
        case buy(Product)
        case restore
        case block(CatalogPack)
    }

    private enum Phase {
        case loading
        case loaded([CatalogPack])
        case failed(String)
    }
}

private struct PackCard: View {
    let title: String
    let description: String
    /// The START clip's line, as a taste of the pack.
    let line: String?
    let isExplicit: Bool
    /// "by …" for a community pack; nil for Hypeman's own.
    var ownerName: String?
    let state: PackState
    let use: () -> Void
    var buy: () -> Void = {}
    let open: () -> Void
    var report: () -> Void = {}
    var block: () -> Void = {}

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Text(title)
                    .font(Theme.text(20, weight: .bold, relativeTo: .title3))
                if isExplicit {
                    Text("EXPLICIT")
                        .font(Theme.text(11, weight: .bold, relativeTo: .caption2))
                        .kerning(1.2)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 3)
                        .overlay(RoundedRectangle(cornerRadius: 4).stroke(Theme.muted))
                        .foregroundStyle(Theme.muted)
                }
                Spacer(minLength: 0)
                if let ownerName {
                    Menu {
                        Button("Report pack", systemImage: "flag", action: report)
                        Button("Block \(ownerName)", systemImage: "hand.raised", role: .destructive, action: block)
                    } label: {
                        Label("More", systemImage: "ellipsis")
                            .labelStyle(.iconOnly)
                            .font(.system(size: 17, weight: .bold))
                            .frame(width: 44, height: 44)
                            .contentShape(.rect)
                    }
                    .foregroundStyle(Theme.muted)
                }
            }
            if let ownerName {
                HStack(spacing: 8) {
                    Text("by \(ownerName)")
                        .font(Theme.text(14, weight: .semibold, relativeTo: .subheadline))
                    Text("COMMUNITY")
                        .font(Theme.text(11, weight: .bold, relativeTo: .caption))
                        .kerning(1.2)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 3)
                        .background(Theme.accent, in: .rect(cornerRadius: 4))
                        .foregroundStyle(Theme.onAccent)
                }
            }
            Text(description)
                .font(Theme.text(15, relativeTo: .subheadline))
                .foregroundStyle(Theme.muted)
            if let line {
                Text("“\(line)”")
                    .font(Theme.text(15, weight: .semibold, relativeTo: .subheadline))
            }
            Button(action: open) {
                Label("See what’s inside", systemImage: "play.rectangle")
                    .font(Theme.text(15, weight: .bold, relativeTo: .subheadline))
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(.rect)
            }
            .buttonStyle(.pressable)
            .accessibilityHint("Shows all four clips of \(title)")
            PackAction(title: title, state: state, use: use, buy: buy)
                .transition(.opacity)
                .id(state)
        }
        .padding(EdgeInsets(top: 16, leading: 18, bottom: 16, trailing: 18))
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18))
        .overlay {
            if state == .using {
                RoundedRectangle(cornerRadius: 18).stroke(Theme.accent, lineWidth: 2)
                    .transition(.opacity)
            }
        }
        .animation(Motion.snappy, value: state)
        .sensoryFeedback(.success, trigger: state) { old, new in old == .downloading && new == .using }
    }
}
