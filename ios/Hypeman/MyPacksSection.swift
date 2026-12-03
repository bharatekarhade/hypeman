import HypemanKit
import OSLog
import SwiftUI

/// Me → Your packs: the packs the user made and where each one is, Make a pack, and the people they blocked. Making a
/// pack needs an account, so signed out it's a sign-in.
struct MyPacksSection: View {
    @State private var account = Account.shared
    @State private var packs: [MyPack]?
    @State private var editing: PackEditing?
    @State private var showSignIn = false
    @State private var showBlocked = false
    @State private var failure: String?

    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "MyPacksSection")

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if account.isSignedIn {
                if let packs {
                    ForEach(packs) { pack in
                        MyPackRow(pack: pack) { editing = .existing(pack.id) }
                    }
                } else if failure == nil {
                    ProgressView()
                        .frame(maxWidth: .infinity, minHeight: 60)
                }
                if let failure {
                    Text(failure)
                        .font(Theme.text(14, relativeTo: .footnote))
                        .foregroundStyle(Theme.muted)
                }
                makeButton { editing = .new }
                blockedRow
            } else {
                Text("Make your own pack of yells for everyone in the Community shelf. Sign in first, so it’s yours.")
                    .font(Theme.text(15, relativeTo: .subheadline))
                    .foregroundStyle(Theme.muted)
                makeButton { showSignIn = true }
            }
        }
        .task(id: account.isSignedIn) { await load() }
        .tabSheet(item: $editing, onDismiss: { Task { await load() } }) { editing in
            PackEditorSheet(packID: editing.packID)
        }
        .tabSheet(isPresented: $showSignIn) { AccountSheet() }
        .tabSheet(isPresented: $showBlocked) { BlockedSheet() }
        .onChange(of: account.isSignedIn) { _, signedIn in
            if signedIn && showSignIn {
                showSignIn = false
                editing = .new
            }
        }
    }

    private func makeButton(_ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label("MAKE A PACK", systemImage: "plus")
                .font(Theme.display(20, relativeTo: .headline))
                .kerning(1.2)
                .frame(maxWidth: .infinity, minHeight: 52)
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(Theme.ink, lineWidth: 1.5))
        }
        .buttonStyle(.plain)
    }

    private var blockedRow: some View {
        Button { showBlocked = true } label: {
            HStack {
                Text("Blocked people")
                    .font(Theme.text(16, weight: .semibold))
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(Theme.muted)
            }
            .padding(.horizontal, 16)
            .frame(minHeight: 48)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    private func load() async {
        guard account.isSignedIn else {
            packs = nil
            return
        }
        do {
            packs = try await PackMaker.shared.packs()
            failure = nil
        } catch {
            log.error("Could not load my packs: \(error)")
            failure = "Couldn’t load your packs. Check your connection."
        }
    }
}

/// Which pack the editor is open on: a new one, or one of the user's.
enum PackEditing: Identifiable, Hashable {
    case new
    case existing(UUID)

    var id: String {
        switch self {
        case .new: "new"
        case .existing(let id): id.uuidString
        }
    }

    var packID: UUID? {
        if case .existing(let id) = self { id } else { nil }
    }
}

private struct MyPackRow: View {
    let pack: MyPack
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(pack.title)
                        .font(Theme.text(17, weight: .bold))
                        .lineLimit(1)
                    Text("\(pack.clips.filter { $0.status == .ready }.count) of 4 clips")
                        .font(Theme.text(13, relativeTo: .footnote))
                        .foregroundStyle(Theme.muted)
                }
                Spacer(minLength: 8)
                PackStatusChip(pack: pack)
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(Theme.muted)
            }
            .padding(EdgeInsets(top: 10, leading: 16, bottom: 10, trailing: 12))
            .frame(minHeight: 56)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

/// Draft, In review, Live, Needs changes, Taken down or Removed.
struct PackStatusChip: View {
    let pack: MyPack

    var body: some View {
        let (label, highlighted) = switch pack.status {
        case .draft: ("DRAFT", false)
        case .inReview: ("IN REVIEW", true)
        case .published: ("LIVE", true)
        case .rejected: ("NEEDS CHANGES", false)
        case .removed: (pack.takenDown ? "TAKEN DOWN" : "REMOVED", false)
        }
        Text(label)
            .font(Theme.text(11, weight: .bold, relativeTo: .caption2))
            .kerning(1.1)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(highlighted ? Theme.accent : Color.clear, in: .rect(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).stroke(highlighted ? Color.clear : Theme.muted))
            .foregroundStyle(highlighted ? Theme.onAccent : (pack.status == .rejected || pack.takenDown ? Color.red : Theme.muted))
    }
}

/// The people the user blocked, each named by one of their packs, to unblock.
struct BlockedSheet: View {
    @State private var people: [BlockedPerson]?
    @State private var failure: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .top) {
                    Text("BLOCKED")
                        .font(Theme.display(36))
                        .accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 12)
                    CloseButton()
                }
                Text("Their packs don’t show for you in the store.")
                    .font(Theme.text(15, relativeTo: .subheadline))
                    .foregroundStyle(Theme.muted)
                if let people {
                    if people.isEmpty {
                        Text("You haven’t blocked anyone.")
                            .font(Theme.text(16))
                            .frame(maxWidth: .infinity, minHeight: 80)
                    }
                    ForEach(people) { person in
                        HStack {
                            Text(person.name ?? "Someone")
                                .font(Theme.text(17, weight: .bold))
                            Spacer()
                            Button("Unblock") { unblock(person) }
                                .font(Theme.text(15, weight: .bold))
                                .foregroundStyle(Theme.ink)
                                .frame(minHeight: 44)
                        }
                        .padding(.horizontal, 16)
                        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
                    }
                } else if failure == nil {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 80)
                }
                if let failure {
                    Text(failure)
                        .font(Theme.text(14, relativeTo: .footnote))
                        .foregroundStyle(Color.red)
                }
            }
            .padding(EdgeInsets(top: 24, leading: 20, bottom: 24, trailing: 20))
        }
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
        .task { await load() }
    }

    private func load() async {
        do {
            people = try await Community.shared.blocked()
            failure = nil
        } catch {
            failure = (error as? APIError)?.message ?? "Couldn’t load the list. Check your connection."
        }
    }

    private func unblock(_ person: BlockedPerson) {
        Task {
            do {
                try await Community.shared.unblock(person)
                await load()
            } catch {
                failure = (error as? APIError)?.message ?? "Couldn’t unblock them. Please try again."
            }
        }
    }
}
