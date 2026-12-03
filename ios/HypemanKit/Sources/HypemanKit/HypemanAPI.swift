import Foundation

/// The backend's REST API. Every failure comes back as `{code, message, requestId}`, thrown as an `APIError`.
public struct HypemanAPI: Sendable {
    /// Talks to the server named by `HypemanAPIBaseURL` in the app's Info.plist.
    public static let shared = HypemanAPI(baseURL: configuredBaseURL)

    public let baseURL: URL
    private let session: URLSession

    public init(baseURL: URL, session: URLSession = .shared) {
        self.baseURL = baseURL
        self.session = session
    }

    /// Published packs. Public: the store shows them before anyone signs in. Signed in (pass the token), packs from
    /// people the user blocked are left out.
    public func catalog(accessToken: String? = nil) async throws -> [CatalogPack] {
        try await send("GET", "v1/packs", token: accessToken)
    }

    /// Reports a pack in the store. Works signed out (no token).
    public func report(_ packID: UUID, reason: ReportReason, note: String?, accessToken: String?) async throws {
        let _: Empty = try await send("POST", "v1/packs/\(packID.uuidString.lowercased())/report",
                                      body: ReportBody(reason: reason, note: note), token: accessToken)
    }

    /// Blocks whoever made the pack: none of their packs show for this user any more.
    public func block(byPack packID: UUID, accessToken: String) async throws {
        let _: Empty = try await send("POST", "v1/me/blocks", body: ["packId": packID.uuidString.lowercased()], token: accessToken)
    }

    public func unblock(byPack packID: UUID, accessToken: String) async throws {
        let _: Empty = try await send("DELETE", "v1/me/blocks/\(packID.uuidString.lowercased())", token: accessToken)
    }

    /// The people the user blocked, newest first.
    public func blocked(accessToken: String) async throws -> [BlockedPerson] {
        try await send("GET", "v1/me/blocks", token: accessToken)
    }

    /// Which of these packs (the ones on this phone) were taken down for breaking the rules, to delete them. Public.
    public func takenDown(_ packIDs: [UUID]) async throws -> [UUID] {
        let response: TakenDownResponse = try await send("POST", "v1/packs/taken-down", body: ["packIds": packIDs])
        return response.takenDown
    }

    /// A pack in the store before it's used or bought: every clip's still and line, and the clips that can be watched.
    /// Needs no sign-in, and doesn't count as a download.
    public func preview(of packID: UUID) async throws -> [PreviewClip] {
        let response: PreviewResponse = try await send("GET", "v1/packs/\(packID.uuidString.lowercased())/preview")
        return response.clips
    }

    /// Fresh signed links to a pack's videos. They expire within the hour, so download straight away. A free pack needs
    /// no sign-in (pass no token); a paid one needs sign-in and the user's purchase, which the pack's StoreKit
    /// transaction (its jwsRepresentation) proves before the server has recorded it.
    ///
    /// - Parameter update: true when refreshing a pack the phone already has, after it was edited; the server doesn't
    ///   count that as a download.
    public func media(for packID: UUID, accessToken: String?, signedTransaction: String? = nil,
                      update: Bool = false) async throws -> [ClipMedia] {
        let body = signedTransaction != nil || update ? MediaBody(signedTransaction: signedTransaction, update: update ? true : nil) : nil
        let response: MediaResponse = try await send("POST", "v1/packs/\(packID.uuidString.lowercased())/media",
                                                     body: body, token: accessToken)
        return response.clips
    }

    /// What the user has paid for.
    public func entitlements(accessToken: String) async throws -> Entitlements {
        try await send("GET", "v1/purchases", token: accessToken)
    }

    /// Reports a StoreKit purchase or restore; the server checks Apple's signature. Returns what the user owns now.
    public func recordPurchase(signedTransaction: String, accessToken: String) async throws -> Entitlements {
        try await send("POST", "v1/purchases", body: ["signedTransaction": signedTransaction], token: accessToken)
    }

    /// The most goals one push may carry.
    public static let maxGoalsPerPush = 500

    /// The goals changed after `since`, deletions included, or with no `since`, every goal the account has. Pass the
    /// page's cursor as `since` next time.
    public func goals(since: Date?, accessToken: String) async throws -> GoalPage {
        let query = since.map { [URLQueryItem(name: "since", value: Self.instant($0))] } ?? []
        return try await send("GET", "v1/goals", query: query, token: accessToken)
    }

    /// Up to `maxGoalsPerPush` changes. The server keeps whichever change to a goal is newest, so sending one twice is fine.
    public func pushGoals(_ goals: [RemoteGoal], accessToken: String) async throws {
        let _: Empty = try await send("PUT", "v1/goals", body: ["goals": goals], token: accessToken)
    }

    /// Signs in with the identity token Apple returned, which carries the SHA-256 of `nonce`. A device has one account
    /// at a time: whoever was signed in on it before is signed out there.
    public func signInWithApple(identityToken: String, nonce: String, deviceID: UUID) async throws -> SignInResponse {
        try await send("POST", "v1/auth/apple", body: ["identityToken": identityToken, "nonce": nonce, "deviceId": deviceID.uuidString])
    }

    /// Swaps a refresh token for a new pair. Each refresh token works once; sending one twice signs the device out.
    public func refresh(_ refreshToken: String) async throws -> TokenPair {
        try await send("POST", "v1/auth/refresh", body: ["refreshToken": refreshToken])
    }

    public func logout(refreshToken: String, accessToken: String) async throws {
        let _: Empty = try await send("POST", "v1/auth/logout", body: ["refreshToken": refreshToken], token: accessToken)
    }

    public func me(accessToken: String) async throws -> Me {
        try await send("GET", "v1/me", token: accessToken)
    }

    /// The name shown as "by …" on the user's packs, and in their account.
    public func rename(_ displayName: String, accessToken: String) async throws -> User {
        try await send("PATCH", "v1/me", body: ["displayName": displayName], token: accessToken)
    }

    // MARK: The user's own packs

    public func myPacks(accessToken: String) async throws -> [MyPack] {
        try await send("GET", "v1/me/packs", token: accessToken)
    }

    /// One pack, with short-lived links to its ready clips.
    public func myPack(_ packID: UUID, accessToken: String) async throws -> MyPack {
        try await send("GET", "v1/me/packs/\(Self.path(packID))", token: accessToken)
    }

    public func createPack(title: String, description: String, isExplicit: Bool, accessToken: String) async throws -> MyPack {
        try await send("POST", "v1/me/packs", body: PackDetails(title: title, description: description, isExplicit: isExplicit),
                       token: accessToken)
    }

    public func editPack(_ packID: UUID, title: String, description: String, isExplicit: Bool,
                         accessToken: String) async throws -> MyPack {
        try await send("PATCH", "v1/me/packs/\(Self.path(packID))",
                       body: PackDetails(title: title, description: description, isExplicit: isExplicit), token: accessToken)
    }

    /// A draft, rejected or in-review pack is deleted; a live one leaves the store (people who have it keep it).
    public func deletePack(_ packID: UUID, accessToken: String) async throws {
        let _: Empty = try await send("DELETE", "v1/me/packs/\(Self.path(packID))", token: accessToken)
    }

    /// Step one of a clip: a signed link to PUT the file to.
    public func requestClipUpload(_ packID: UUID, role: ClipRole, caption: String, contentType: String, sizeBytes: Int64,
                                  trim: ClipTrim?, accessToken: String) async throws -> ClipUpload {
        let body = UploadBody(role: role, caption: caption, contentType: contentType, sizeBytes: sizeBytes,
                              trimStartMs: trim?.startMs, trimEndMs: trim?.endMs)
        return try await send("POST", "v1/me/packs/\(Self.path(packID))/clips", body: body, token: accessToken)
    }

    /// Step two: the file itself, straight to storage. `progress` gets 0…1 as it goes.
    public func put(_ file: URL, to upload: ClipUpload, progress: (@Sendable (Double) -> Void)? = nil) async throws {
        var request = URLRequest(url: upload.uploadUrl)
        request.httpMethod = "PUT"
        for (name, value) in upload.headers {
            request.setValue(value, forHTTPHeaderField: name)
        }
        let delegate = progress.map(UploadProgress.init)
        let (_, response) = try await session.upload(for: request, fromFile: file, delegate: delegate)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            throw APIError(code: "UPLOAD_FAILED", message: "The upload didn’t go through. Check your connection and try again.",
                           requestId: nil)
        }
    }

    /// Step three, once the PUT has finished: the server starts processing it.
    public func completeClip(_ clipID: UUID, accessToken: String) async throws -> MyClip {
        try await send("POST", "v1/me/clips/\(Self.path(clipID))/complete", token: accessToken)
    }

    public func editLine(_ clipID: UUID, caption: String, accessToken: String) async throws -> MyClip {
        try await send("PATCH", "v1/me/clips/\(Self.path(clipID))", body: ["caption": caption], token: accessToken)
    }

    /// Into review. `termsAccepted`: the user ticked that the clips are theirs and they accept the community rules.
    public func submit(_ packID: UUID, termsAccepted: Bool, accessToken: String) async throws -> MyPack {
        try await send("POST", "v1/me/packs/\(Self.path(packID))/submit", body: ["termsAccepted": termsAccepted], token: accessToken)
    }

    private static func path(_ id: UUID) -> String {
        id.uuidString.lowercased()
    }

    /// An Apple account needs a fresh authorization code from Sign in with Apple, so the server can revoke the sign-in.
    public func deleteAccount(appleAuthorizationCode: String?, accessToken: String) async throws {
        let body = appleAuthorizationCode.map { ["appleAuthorizationCode": $0] }
        let _: Empty = try await send("DELETE", "v1/me", body: body, token: accessToken)
    }

    private func send<T: Decodable>(_ method: String, _ path: String, query: [URLQueryItem] = [], body: (any Encodable)? = nil,
                                    token: String? = nil) async throws -> T {
        var url = baseURL.appending(path: path)
        if !query.isEmpty {
            url.append(queryItems: query)
        }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try Self.encoder.encode(body)
        }
        if let token {
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        let (data, response) = try await session.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            throw (try? JSONDecoder().decode(APIError.self, from: data))
                ?? APIError(code: "HTTP_\(status)", message: "Something went wrong on our side. Please try again.", requestId: nil)
        }
        if T.self == Empty.self {
            return Empty() as! T
        }
        return try Self.decoder.decode(T.self, from: data)
    }

    /// Instants come as ISO 8601, with or without fractions of a second.
    private static let decoder: JSONDecoder = {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .custom { decoder in
            let container = try decoder.singleValueContainer()
            let text = try container.decode(String.self)
            let whole = text.replacingOccurrences(of: #"\.\d+"#, with: "", options: .regularExpression)
            guard let date = try? Date(whole, strategy: .iso8601) else {
                throw DecodingError.dataCorruptedError(in: container, debugDescription: "Not an ISO 8601 instant: \(text)")
            }
            return date
        }
        return decoder
    }()

    /// Instants go as ISO 8601 in UTC, to the millisecond, as the server expects.
    private static let encoder: JSONEncoder = {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .custom { date, encoder in
            var container = encoder.singleValueContainer()
            try container.encode(instant(date))
        }
        return encoder
    }()

    private static func instant(_ date: Date) -> String {
        date.formatted(Date.ISO8601FormatStyle(includingFractionalSeconds: true))
    }

    /// For 202 and 204 responses.
    private struct Empty: Decodable {}

    /// `HypemanAPIBaseURL` from the app's Info.plist, filled in from the `HYPEMAN_API_BASE_URL` build setting. A debug
    /// build without one (tests, previews) uses a server on this Mac. A release build without one would fail every call,
    /// so it stops at launch, where the first TestFlight run shows it.
    private static var configuredBaseURL: URL {
        if let value = Bundle.main.object(forInfoDictionaryKey: "HypemanAPIBaseURL") as? String,
           let url = URL(string: value), url.host() != nil {
            return url
        }
        #if DEBUG
        return URL(string: "http://localhost:8080")!
        #else
        fatalError("HypemanAPIBaseURL is missing from Info.plist: set HYPEMAN_API_BASE_URL for this build configuration.")
        #endif
    }

    private struct MediaResponse: Decodable {
        let clips: [ClipMedia]
    }

    private struct PackDetails: Encodable {
        let title: String
        let description: String
        let isExplicit: Bool
    }

    private struct UploadBody: Encodable {
        let role: ClipRole
        let caption: String
        let contentType: String
        let sizeBytes: Int64
        let trimStartMs: Int?
        let trimEndMs: Int?
    }

    private final class UploadProgress: NSObject, URLSessionTaskDelegate, Sendable {
        let report: @Sendable (Double) -> Void

        init(_ report: @escaping @Sendable (Double) -> Void) {
            self.report = report
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didSendBodyData bytesSent: Int64, totalBytesSent: Int64,
                        totalBytesExpectedToSend: Int64) {
            guard totalBytesExpectedToSend > 0 else { return }
            report(Double(totalBytesSent) / Double(totalBytesExpectedToSend))
        }
    }

    private struct ReportBody: Encodable {
        let reason: ReportReason
        let note: String?
    }

    private struct TakenDownResponse: Decodable {
        let takenDown: [UUID]
    }

    private struct MediaBody: Encodable {
        let signedTransaction: String?
        let update: Bool?
    }

    private struct PreviewResponse: Decodable {
        let clips: [PreviewClip]
    }
}

public struct SignInResponse: Decodable, Sendable {
    public let accessToken: String
    public let accessTokenExpiresAt: Date
    public let refreshToken: String
    public let user: User
}

public struct TokenPair: Decodable, Sendable {
    public let accessToken: String
    public let accessTokenExpiresAt: Date
    public let refreshToken: String
}

public struct User: Codable, Equatable, Sendable {
    public let id: UUID
    public let displayName: String?
}

public struct Me: Decodable, Equatable, Sendable {
    public struct Identity: Decodable, Equatable, Sendable {
        public let provider: String
        public let email: String?
    }

    public let user: User
    public let identities: [Identity]
}

public struct Entitlements: Decodable, Equatable, Sendable {
    /// Packs the user bought.
    public let packIds: [UUID]
    /// The ones among them that were pulled from the store, so they can still be downloaded again.
    public let pulledPacks: [CatalogPack]

    public init(packIds: [UUID], pulledPacks: [CatalogPack] = []) {
        self.packIds = packIds
        self.pulledPacks = pulledPacks
    }

    public init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        packIds = try container.decode([UUID].self, forKey: .packIds)
        // A server from before packs could be pulled leaves it out.
        pulledPacks = try container.decodeIfPresent([CatalogPack].self, forKey: .pulledPacks) ?? []
    }

    private enum CodingKeys: String, CodingKey {
        case packIds, pulledPacks
    }
}

/// A goal as the server has it, or its deletion. The id is the one this app gave the goal.
public struct RemoteGoal: Codable, Equatable, Sendable {
    public var id: UUID
    /// Nil for a deletion.
    public var title: String?
    /// Nil for a deletion.
    public var sortIndex: Int?
    public var reminderAt: Date?
    public var startedAt: Date?
    public var completedAt: Date?
    public var motivatorId: String?
    /// When the change was made, on whichever device made it.
    public var changedAt: Date
    public var deleted: Bool

    public init(id: UUID, title: String?, sortIndex: Int?, reminderAt: Date?, startedAt: Date?, completedAt: Date?,
                motivatorId: String?, changedAt: Date, deleted: Bool) {
        self.id = id
        self.title = title
        self.sortIndex = sortIndex
        self.reminderAt = reminderAt
        self.startedAt = startedAt
        self.completedAt = completedAt
        self.motivatorId = motivatorId
        self.changedAt = changedAt
        self.deleted = deleted
    }
}

public struct GoalPage: Decodable, Sendable {
    public let goals: [RemoteGoal]
    /// Pass as `since` on the next pull.
    public let cursor: Date
}

public struct APIError: Error, Decodable, Equatable, LocalizedError, Sendable {
    public let code: String
    public let message: String
    /// Quote it in bug reports: it's on the server's log lines for this request.
    public let requestId: String?

    public init(code: String, message: String, requestId: String?) {
        self.code = code
        self.message = message
        self.requestId = requestId
    }

    public var errorDescription: String? { message }
}
