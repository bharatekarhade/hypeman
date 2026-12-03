import Foundation

/// A published pack as the store lists it, from `GET /v1/packs`. No media links: those are signed on demand.
public struct CatalogPack: Codable, Identifiable, Hashable, Sendable {
    public let id: UUID
    public let slug: String
    public let title: String
    public let description: String
    public let isExplicit: Bool
    public let isFree: Bool
    /// In role order: START, REMINDER, NAG, CONGRATS.
    public let clips: [CatalogClip]
    /// The App Store product a paid pack is sold as; nil for a free pack.
    public var productId: String? = nil
    /// Goes up whenever the pack's details, lines or clips change, so a phone that has it knows to download it again.
    public var contentVersion: Int? = nil
    /// Shown as "by …": the maker's name, "Hypeman" for Hypeman's own packs.
    public var ownerName: String? = nil
    /// One of Hypeman's own packs (the Featured shelf); false for a community pack someone made.
    public var featured: Bool? = nil

    /// Hypeman's own, for a server that doesn't say.
    public var isFeatured: Bool { featured ?? true }

    /// The content version, 1 for a server that doesn't send one.
    public var version: Int { contentVersion ?? 1 }
}

public struct CatalogClip: Codable, Hashable, Sendable {
    public let role: ClipRole
    /// The spoken line, shown on screen while the clip plays.
    public let caption: String
}

/// One clip's signed download links, from `POST /v1/packs/{id}/media`. They expire within the hour.
public struct ClipMedia: Codable, Hashable, Sendable {
    public let role: ClipRole
    public let caption: String
    public let videoUrl: URL
    /// The notification sound, or nil for a clip processed before the server made them.
    public var alarmUrl: URL?
}

/// One clip as the store previews it, from `GET /v1/packs/{id}/preview`. The links are signed and expire within the hour.
public struct PreviewClip: Codable, Hashable, Sendable {
    public let role: ClipRole
    public let caption: String
    /// A still from the clip.
    public var thumbUrl: URL?
    /// The clip to watch, or nil when it's kept for buyers: a paid pack previews only its START clip.
    public var videoUrl: URL?
}

/// Why someone reports a pack; the server's ReportReason.
public enum ReportReason: String, Codable, CaseIterable, Sendable {
    case copyright = "COPYRIGHT"
    case offensive = "OFFENSIVE"
    case impersonation = "IMPERSONATION"
    case childSafety = "CHILD_SAFETY"
    case spam = "SPAM"
    case other = "OTHER"
}

/// Someone the user blocked, from `GET /v1/me/blocks`: named, and unblocked, by one of their packs. Their account id
/// never reaches the phone.
public struct BlockedPerson: Codable, Hashable, Identifiable, Sendable {
    public let packId: UUID
    public let name: String?
    public let blockedAt: Date

    public var id: UUID { packId }
}
