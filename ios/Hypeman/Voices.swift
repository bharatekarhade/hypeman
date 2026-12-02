import Foundation
import HypemanKit
import Observation

/// The voice library as the screens see it. More than one screen changes it, so a change made on one shows on the
/// others, and pending reminders are rebuilt to play the new voice straight away.
@MainActor
@Observable
final class Voices {
    static let shared = Voices()

    @ObservationIgnored private let library = MotivatorLibrary.shared
    private(set) var all: [Motivator]
    private(set) var defaultID: String
    private(set) var shuffle: Bool

    private init() {
        all = library.all
        defaultID = library.defaultID
        shuffle = library.shuffle
    }

    /// The default voice's name.
    var defaultTitle: String {
        library.motivator(defaultID)?.title ?? "Default pack"
    }

    func use(_ id: String) {
        library.defaultID = id
        refresh()
    }

    func setShuffle(_ on: Bool) {
        library.shuffle = on
        refresh()
    }

    func remove(_ id: String) throws {
        defer { refresh() }
        try library.remove(id)
    }

    func hasPack(_ packID: UUID) -> Bool {
        library.hasPack(packID)
    }

    /// Downloads the pack's clips into the library and makes it the default voice.
    func install(_ pack: CatalogPack, media: [ClipMedia]) async throws {
        let voice = try await library.install(pack, media: media)
        use(voice.id)
    }

    /// Downloads an edited pack again over the copy on the phone. The voice in use stays the same, and reminders are
    /// rebuilt so they play the new sounds.
    func update(_ pack: CatalogPack, media: [ClipMedia]) async throws {
        try await library.install(pack, media: media)
        refresh()
    }

    /// The packs on this phone that the store has a newer version of.
    func outdated(_ catalog: [CatalogPack]) -> [CatalogPack] {
        library.outdated(catalog)
    }

    /// Reads the library again, after something else changed it (a new recording), and rebuilds the reminders.
    func refresh() {
        all = library.all
        defaultID = library.defaultID
        shuffle = library.shuffle
        Reminders.sync(in: GoalStore.container.mainContext)
    }
}
