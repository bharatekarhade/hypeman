import Foundation

/// Where a pack is, from the server's PackStatus.
public enum PackStatus: String, Codable, Sendable {
    case draft = "DRAFT"
    case inReview = "IN_REVIEW"
    case published = "PUBLISHED"
    case rejected = "REJECTED"
    case removed = "REMOVED"
}

/// Where a clip is in upload and processing, from the server's ClipStatus.
public enum ClipStatus: String, Codable, Sendable {
    case uploading = "UPLOADING"
    case processing = "PROCESSING"
    case ready = "READY"
    case failed = "FAILED"
}

/// One of the user's own packs, from `/v1/me/packs`.
public struct MyPack: Codable, Hashable, Identifiable, Sendable {
    public let id: UUID
    public let title: String
    public let description: String
    public let isExplicit: Bool
    public let status: PackStatus
    /// The "by …" name, saved when it was submitted; nil before.
    public let ownerName: String?
    public let submittedAt: Date?
    /// Why it came back from review, to fix and submit again.
    public let rejectionReason: String?
    /// Taken out of the store for breaking the rules, with takedownReason.
    public let takenDown: Bool
    public let takedownReason: String?
    public let clips: [MyClip]

    /// Only a draft or a rejected pack can change.
    public var isChangeable: Bool { status == .draft || status == .rejected }

    public func clip(_ role: ClipRole) -> MyClip? {
        clips.first { $0.role == role }
    }

    /// Ready to submit: changeable and all four clips ready.
    public var isComplete: Bool {
        ClipRole.allCases.allSatisfy { clip($0)?.status == .ready }
    }

    /// A clip still uploading or being processed, so the screen keeps checking.
    public var isProcessing: Bool {
        clips.contains { $0.status == .uploading || $0.status == .processing }
    }
}

public struct MyClip: Codable, Hashable, Identifiable, Sendable {
    public let id: UUID
    public let role: ClipRole
    public let caption: String?
    public let status: ClipStatus
    public let failureReason: String?
    /// With videoUrl, short-lived links to the processed clip; nil until it's ready, and in the list of packs.
    public let thumbUrl: URL?
    public let videoUrl: URL?
    public let durationMs: Int?
}

/// Step one of a clip: where to PUT the file, and the headers to send with it.
public struct ClipUpload: Decodable, Sendable {
    public let clipId: UUID
    public let uploadUrl: URL
    public let headers: [String: String]
    public let expiresAt: Date
}

/// The part of a source to keep, in milliseconds.
public struct ClipTrim: Equatable, Sendable {
    public var startMs: Int
    public var endMs: Int

    public init(startMs: Int, endMs: Int) {
        self.startMs = startMs
        self.endMs = endMs
    }

    /// The longest a clip can be.
    public static let maxLengthMs = 15_000
}

/// What can be uploaded as a clip: the server's limits, checked here first so nobody waits on a doomed upload.
public enum ClipSource {
    public static let maxBytes: Int64 = 150 * 1024 * 1024
    public static let maxDurationSeconds: Double = 180

    /// The content type the server takes for a file, from its extension; nil for anything else.
    public static func contentType(for file: URL) -> String? {
        switch file.pathExtension.lowercased() {
        case "mp4", "m4v": "video/mp4"
        case "mov": "video/quicktime"
        case "m4a": "audio/mp4"
        case "aac": "audio/aac"
        case "mp3": "audio/mpeg"
        case "wav": "audio/wav"
        case "caf": "audio/x-caf"
        default: nil
        }
    }
}
