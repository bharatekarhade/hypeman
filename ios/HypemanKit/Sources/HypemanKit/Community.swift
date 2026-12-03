import Foundation
import OSLog

/// The store's community side as the app uses it: the catalog as this user sees it, reporting, blocking, and dropping
/// packs that were taken down. Signed-in calls go through the account, which refreshes its session as needed.
@MainActor
public final class Community {
    public static let shared = Community(account: .shared, api: .shared, library: .shared)

    private let account: Account
    private let api: HypemanAPI
    private let library: MotivatorLibrary
    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "Community")

    public init(account: Account, api: HypemanAPI, library: MotivatorLibrary) {
        self.account = account
        self.api = api
        self.library = library
    }

    /// The store: signed in, without packs from people the user blocked.
    public func catalog() async throws -> [CatalogPack] {
        guard account.isSignedIn else { return try await api.catalog() }
        return try await account.authorized { [api] token in try await api.catalog(accessToken: token) }
    }

    /// Reports a pack, as the signed-in user or signed out.
    public func report(_ pack: CatalogPack, reason: ReportReason, note: String?) async throws {
        let trimmed = note?.trimmingCharacters(in: .whitespacesAndNewlines)
        let text = trimmed?.isEmpty == false ? trimmed : nil
        guard account.isSignedIn else {
            return try await api.report(pack.id, reason: reason, note: text, accessToken: nil)
        }
        try await account.authorized { [api] token in try await api.report(pack.id, reason: reason, note: text, accessToken: token) }
    }

    /// Blocks whoever made the pack. Needs sign-in.
    public func block(_ pack: CatalogPack) async throws {
        try await account.authorized { [api] token in try await api.block(byPack: pack.id, accessToken: token) }
    }

    public func unblock(_ person: BlockedPerson) async throws {
        try await account.authorized { [api] token in try await api.unblock(byPack: person.packId, accessToken: token) }
    }

    public func blocked() async throws -> [BlockedPerson] {
        try await account.authorized { [api] token in try await api.blocked(accessToken: token) }
    }

    /// Deletes the packs on this phone that were taken down for breaking the rules: their files, their sounds, and the
    /// default voice falls back if it was one of them. Returns how many went.
    @discardableResult
    public func dropTakenDown() async throws -> Int {
        let installed = library.all.filter { $0.kind == .pack }.compactMap { MotivatorLibrary.packUUID(of: $0.id) }
        guard !installed.isEmpty else { return 0 }
        let takenDown = try await api.takenDown(installed)
        for packID in takenDown {
            do {
                try library.remove(MotivatorLibrary.packID(packID))
            } catch {
                log.error("Could not delete taken-down pack \(packID): \(error)")
            }
        }
        return takenDown.count
    }
}
