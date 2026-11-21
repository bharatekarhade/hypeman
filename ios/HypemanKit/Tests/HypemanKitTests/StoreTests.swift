import Foundation
import Testing
@testable import HypemanKit

/// Who may use which pack. Buying goes through StoreKit and the server; these are the rules the app applies to what each
/// of them says.
struct StoreTests {
    let free = CatalogPack(id: UUID(), slug: "free", title: "Free", description: "", isExplicit: false, isFree: true, clips: [])
    let paid = CatalogPack(id: UUID(), slug: "coach", title: "Coach", description: "", isExplicit: false, isFree: false, clips: [],
                           productId: "com.hypeman.pack.coach")

    @Test func freePacksNeedNothing() {
        #expect(Store.owns(free, nil, LocalEntitlements()))
    }

    @Test func aPaidPackNeedsBuying() {
        #expect(!Store.owns(paid, nil, LocalEntitlements()))
        #expect(!Store.owns(paid, Entitlements(packIds: []), LocalEntitlements()))
        #expect(Store.owns(paid, Entitlements(packIds: [paid.id]), LocalEntitlements()))
    }

    @Test func aPulledPackYouOwnJoinsTheListAfterTheCatalog() {
        let pulled = CatalogPack(id: UUID(), slug: "gone", title: "Gone", description: "", isExplicit: false, isFree: false,
                                 clips: [], productId: "com.hypeman.pack.gone")
        let owned = Entitlements(packIds: [paid.id, pulled.id], pulledPacks: [pulled])

        #expect(Store.shelf([free, paid], owned).map(\.id) == [free.id, paid.id, pulled.id])
        #expect(Store.owns(pulled, owned, LocalEntitlements()))
    }

    @Test func theListIsJustTheCatalogWithoutPulledPacks() {
        #expect(Store.shelf([free, paid], nil).map(\.id) == [free.id, paid.id])
        #expect(Store.shelf([free, paid], Entitlements(packIds: [paid.id])).map(\.id) == [free.id, paid.id])
    }

    @Test func aPackInBothIsListedOnce() {
        #expect(Store.shelf([paid], Entitlements(packIds: [paid.id], pulledPacks: [paid])).map(\.id) == [paid.id])
    }

    @Test func purchasesDecodeWithAndWithoutPulledPacks() throws {
        let id = UUID()
        let withPulled = Data("""
            {"packIds": ["\(id)"], "pulledPacks": [{"id": "\(id)", "slug": "gone", "title": "Gone", "description": "",
             "isExplicit": false, "isFree": false, "productId": "com.hypeman.pack.gone", "clips": [{"role": "START", "caption": "Go."}]}]}
            """.utf8)
        let decoded = try JSONDecoder().decode(Entitlements.self, from: withPulled)
        #expect(decoded.packIds == [id])
        #expect(decoded.pulledPacks.map(\.productId) == ["com.hypeman.pack.gone"])

        let older = try JSONDecoder().decode(Entitlements.self, from: Data(#"{"packIds": []}"#.utf8))
        #expect(older.pulledPacks.isEmpty)
    }

    @Test func aPackBoughtSignedOutIsOwnedThroughStoreKit() {
        #expect(Store.owns(paid, nil, LocalEntitlements(packProductIDs: ["com.hypeman.pack.coach"])))
        #expect(!Store.owns(paid, nil, LocalEntitlements(packProductIDs: ["com.hypeman.pack.other"])))
    }
}
