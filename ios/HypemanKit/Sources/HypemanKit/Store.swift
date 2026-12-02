import Foundation
import Observation
import OSLog
import StoreKit

/// Packs through StoreKit 2, bought one at a time, so every sale is its creator's. Buying, restoring and downloading
/// paid packs need an account, so every purchase and paid download belongs to a user (free packs download signed out): purchases carry their user id as the
/// appAccountToken and are reported to the server. A transaction is finished only once the server has it, so one that fails to report comes back
/// through `Transaction.updates` on the next launch; one that arrives signed out (bought on another device, say) is
/// reported after the next sign-in.
@MainActor
@Observable
public final class Store {
    public static let shared = Store(account: .shared, api: .shared)

    /// Server codes that will never succeed on a retry, so the transaction is finished anyway.
    private static let permanentFailures: Set<String> = ["PURCHASE_ACCOUNT_MISMATCH", "UNKNOWN_PRODUCT", "INVALID_TRANSACTION"]

    public private(set) var products: [String: Product] = [:]
    /// What the server says the signed-in user owns. Nil until loaded, and whenever nobody is signed in.
    public private(set) var entitlements: Entitlements?
    /// What this Apple ID owns according to StoreKit, signed in or not.
    public private(set) var local = LocalEntitlements()

    private let account: Account
    private let api: HypemanAPI
    @ObservationIgnored private var updates: Task<Void, Never>?
    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "Store")

    public init(account: Account, api: HypemanAPI) {
        self.account = account
        self.api = api
    }

    public func owns(_ pack: CatalogPack) -> Bool {
        Self.owns(pack, entitlements, local)
    }

    nonisolated static func owns(_ pack: CatalogPack, _ entitlements: Entitlements?, _ local: LocalEntitlements) -> Bool {
        pack.isFree || entitlements?.packIds.contains(pack.id) == true
            || pack.productId.map(local.packProductIDs.contains) == true
    }

    /// The packs to list: the catalog, then any pulled packs the user owns, which the catalog no longer has, so they can
    /// still be downloaded on a new phone.
    public func shelf(_ catalog: [CatalogPack]) -> [CatalogPack] {
        Self.shelf(catalog, entitlements)
    }

    nonisolated static func shelf(_ catalog: [CatalogPack], _ entitlements: Entitlements?) -> [CatalogPack] {
        let listed = Set(catalog.map(\.id))
        return catalog + (entitlements?.pulledPacks ?? []).filter { !listed.contains($0.id) }
    }

    /// Prices for the catalog's paid packs, in the user's storefront.
    public func loadProducts(for packs: [CatalogPack]) async {
        let ids = Set(packs.compactMap(\.productId))
        do {
            for product in try await Product.products(for: ids) {
                products[product.id] = product
            }
        } catch {
            log.error("Could not load products: \(error)")
        }
    }

    public func refreshEntitlements() async {
        await refreshLocal()
        guard account.isSignedIn else {
            entitlements = nil
            return
        }
        do {
            entitlements = try await account.authorized { [api] token in try await api.entitlements(accessToken: token) }
        } catch {
            log.error("Could not load entitlements: \(error)")
        }
    }

    /// Signed links to a pack's videos, for the signed-in user. A paid pack also sends StoreKit's transaction when this
    /// phone has one, in case the server hasn't recorded the purchase yet.
    /// Links to a pack's clips. A free pack downloads signed out too; signed in, the download still counts as the user's.
    public func media(for pack: CatalogPack, update: Bool = false) async throws -> [ClipMedia] {
        if pack.isFree && !account.isSignedIn {
            return try await api.media(for: pack.id, accessToken: nil, update: update)
        }
        var signedTransaction: String?
        if !pack.isFree, let productID = pack.productId {
            signedTransaction = await Self.current(productID)?.jwsRepresentation
        }
        return try await account.authorized { [api] token in
            try await api.media(for: pack.id, accessToken: token, signedTransaction: signedTransaction, update: update)
        }
    }

    /// Needs sign-in, so the purchase carries the user's id. False when the user cancelled or the purchase waits for
    /// approval (Ask to Buy); an approved one arrives later through `Transaction.updates`.
    public func buy(_ product: Product) async throws -> Bool {
        guard let userID = account.session?.user.id else { throw APIError.signedOut }
        switch try await product.purchase(options: [.appAccountToken(userID)]) {
        case .success(let verification):
            guard case .verified = verification else { throw Self.unverified }
            do {
                try await report(verification)
            } catch {
                // Bought all the same: StoreKit unlocks it on this phone, and the server hears on a later launch.
                log.error("Bought \(product.id) but couldn't report it yet: \(error)")
            }
            return true
        case .pending, .userCancelled:
            return false
        @unknown default:
            return false
        }
    }

    /// Needs sign-in. Asks the App Store for the user's purchases (it may ask for their Apple ID password), then reports
    /// each one.
    public func restore() async throws {
        guard account.isSignedIn else { throw APIError.signedOut }
        try await AppStore.sync()
        try await reportCurrentEntitlements()
    }

    /// Reports what this Apple ID owns without prompting, e.g. right after signing in on a phone that already bought,
    /// including purchases made signed out.
    public func reportCurrentEntitlements() async throws {
        var failure: Error?
        for await verification in Transaction.currentEntitlements {
            do {
                try await report(verification)
            } catch {
                failure = error
            }
        }
        await refreshEntitlements()
        if let failure {
            throw failure
        }
    }

    /// Refunds, Ask to Buy approvals and purchases made on other devices. Call once at launch.
    public func startListening() {
        guard updates == nil else { return }
        updates = Task { [weak self] in
            await self?.refreshEntitlements()
            for await verification in Transaction.updates {
                do {
                    try await self?.report(verification)
                } catch {
                    self?.log.error("Could not report a transaction update: \(error)")
                }
            }
        }
    }

    private func report(_ verification: VerificationResult<Transaction>) async throws {
        guard case .verified(let transaction) = verification else { throw Self.unverified }
        guard account.isSignedIn else {
            // StoreKit keeps it as an entitlement, so it's reported after the next sign-in all the same.
            await transaction.finish()
            await refreshLocal()
            return
        }
        do {
            entitlements = try await account.authorized { [api] token in
                try await api.recordPurchase(signedTransaction: verification.jwsRepresentation, accessToken: token)
            }
            await transaction.finish()
        } catch {
            if let error = error as? APIError, Self.permanentFailures.contains(error.code) {
                await transaction.finish()
            }
            await refreshLocal()
            throw error
        }
        await refreshLocal()
    }

    private static let unverified = APIError(code: "UNVERIFIED_PURCHASE", message: "The App Store couldn’t confirm that purchase. Please try again.",
                                             requestId: nil)

    private func refreshLocal() async {
        var local = LocalEntitlements()
        for await verification in Transaction.currentEntitlements {
            guard case .verified(let transaction) = verification, transaction.revocationDate == nil else { continue }
            local.packProductIDs.insert(transaction.productID)
        }
        self.local = local
    }

    private static func current(_ productID: String) async -> VerificationResult<Transaction>? {
        for await verification in Transaction.currentEntitlements {
            if case .verified(let transaction) = verification, transaction.productID == productID, transaction.revocationDate == nil {
                return verification
            }
        }
        return nil
    }
}

/// What StoreKit says this Apple ID owns, unrevoked.
public struct LocalEntitlements: Equatable, Sendable {
    public var packProductIDs: Set<String> = []

    public init(packProductIDs: Set<String> = []) {
        self.packProductIDs = packProductIDs
    }
}
