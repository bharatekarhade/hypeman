import Foundation
import OSLog

/// Making a community pack, as the signed-in user: a draft, its four clips, then into review. Every call goes through
/// the account, which refreshes its session as needed.
@MainActor
public final class PackMaker {
    public static let shared = PackMaker(account: .shared, api: .shared)


    private let account: Account
    private let api: HypemanAPI
    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "PackMaker")

    public init(account: Account, api: HypemanAPI) {
        self.account = account
        self.api = api
    }

    public func packs() async throws -> [MyPack] {
        try await account.authorized { [api] token in try await api.myPacks(accessToken: token) }
    }

    public func pack(_ id: UUID) async throws -> MyPack {
        try await account.authorized { [api] token in try await api.myPack(id, accessToken: token) }
    }

    public func create(title: String, description: String, isExplicit: Bool) async throws -> MyPack {
        try await account.authorized { [api] token in
            try await api.createPack(title: title.trimmed, description: description.trimmed, isExplicit: isExplicit,
                                     accessToken: token)
        }
    }

    public func edit(_ id: UUID, title: String, description: String, isExplicit: Bool) async throws -> MyPack {
        try await account.authorized { [api] token in
            try await api.editPack(id, title: title.trimmed, description: description.trimmed, isExplicit: isExplicit,
                                   accessToken: token)
        }
    }

    public func delete(_ id: UUID) async throws {
        try await account.authorized { [api] token in try await api.deletePack(id, accessToken: token) }
    }

    /// One clip, start to finish: the server hands out a link, the file goes to it, and the server starts processing.
    /// The clip is READY a little later; reload the pack to see it.
    public func upload(_ file: URL, contentType: String, role: ClipRole, caption: String, trim: ClipTrim?, to packID: UUID,
                       progress: (@Sendable (Double) -> Void)? = nil) async throws {
        let size = try FileManager.default.attributesOfItem(atPath: file.path(percentEncoded: false))[.size] as? Int64 ?? 0
        guard size > 0 else {
            throw APIError(code: "EMPTY_FILE", message: "That file is empty.", requestId: nil)
        }
        guard size <= ClipSource.maxBytes else {
            throw APIError(code: "FILE_TOO_LARGE", message: "That file is over 150 MB. Pick a shorter one.", requestId: nil)
        }
        let upload = try await account.authorized { [api] token in
            try await api.requestClipUpload(packID, role: role, caption: caption.trimmed, contentType: contentType,
                                            sizeBytes: size, trim: trim, accessToken: token)
        }
        try await api.put(file, to: upload, progress: progress)
        _ = try await account.authorized { [api] token in try await api.completeClip(upload.clipId, accessToken: token) }
        log.info("Uploaded the \(role.rawValue) clip of pack \(packID)")
    }

    public func editLine(_ clipID: UUID, caption: String) async throws {
        _ = try await account.authorized { [api] token in try await api.editLine(clipID, caption: caption.trimmed, accessToken: token) }
    }

    /// Into review, shown as "by" the account's display name.
    public func submit(_ id: UUID, termsAccepted: Bool) async throws -> MyPack {
        try await account.authorized { [api] token in try await api.submit(id, termsAccepted: termsAccepted, accessToken: token) }
    }
}

private extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
