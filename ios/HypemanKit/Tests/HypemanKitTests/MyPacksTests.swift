import Foundation
import Testing
@testable import HypemanKit

/// The user's own packs as the app reads them, and the three steps of a clip upload.
@Suite(.serialized)
struct MyPacksTests {
    let api: HypemanAPI

    init() {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MyPacksServer.self]
        api = HypemanAPI(baseURL: URL(string: "https://api.test")!, session: URLSession(configuration: configuration))
        MyPacksServer.requests = []
    }

    @Test func aDraftWithThreeReadyClipsIsNotCompleteAndStillProcessing() async throws {
        let pack = try await api.myPack(MyPacksServer.packID, accessToken: "token")

        #expect(pack.status == .draft)
        #expect(pack.isChangeable)
        #expect(pack.clip(.start)?.status == .ready)
        #expect(pack.clip(.start)?.videoUrl != nil)
        #expect(pack.clip(.congrats) == nil)
        #expect(!pack.isComplete)
        #expect(pack.isProcessing)
    }

    @Test func aClipUploadAsksForALinkPutsTheFileThereThenCompletes() async throws {
        let upload = try await api.requestClipUpload(MyPacksServer.packID, role: .nag, caption: "Still?", contentType: "video/mp4",
                                                     sizeBytes: 5, trim: ClipTrim(startMs: 1_000, endMs: 16_000),
                                                     accessToken: "token")
        let file = FileManager.default.temporaryDirectory.appending(path: "\(UUID().uuidString).mp4")
        try Data("video".utf8).write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }

        try await api.put(file, to: upload)
        let clip = try await api.completeClip(upload.clipId, accessToken: "token")

        #expect(clip.status == .processing)
        #expect(MyPacksServer.requests.map { "\($0.method) \($0.path)" } == [
            "POST /v1/me/packs/\(MyPacksServer.packID.uuidString.lowercased())/clips",
            "PUT /upload/nag.mp4",
            "POST /v1/me/clips/\(upload.clipId.uuidString.lowercased())/complete",
        ])
        let body = try #require(MyPacksServer.requests.first?.body)
        let sent = try JSONSerialization.jsonObject(with: body) as? [String: Any]
        #expect(sent?["role"] as? String == "NAG")
        #expect(sent?["trimStartMs"] as? Int == 1_000)
        #expect(sent?["trimEndMs"] as? Int == 16_000)
        #expect(MyPacksServer.requests[1].headers["Content-Type"] == "video/mp4")
    }

    @Test func onlyTheFileTypesTheServerTakesHaveAContentType() {
        #expect(ClipSource.contentType(for: URL(filePath: "/a/b.MOV")) == "video/quicktime")
        #expect(ClipSource.contentType(for: URL(filePath: "/a/b.m4a")) == "audio/mp4")
        #expect(ClipSource.contentType(for: URL(filePath: "/a/b.gif")) == nil)
    }
}

private final class MyPacksServer: URLProtocol, @unchecked Sendable {
    static let packID = UUID(uuidString: "0199f2a4-6c1e-7d3a-9b2f-3c4d5e6f7a8b")!
    nonisolated(unsafe) static var requests: [(method: String, path: String, headers: [String: String], body: Data?)] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        let url = request.url!
        let method = request.httpMethod ?? "GET"
        Self.requests.append((method, url.path(), request.allHTTPHeaderFields ?? [:], request.httpBody ?? request.httpBodyStream.map(Self.read)))
        let body: String = switch (method, url.path()) {
        case ("POST", let path) where path.hasSuffix("/clips"):
            #"{"clipId": "0199f2a4-0000-7000-8000-00000000000a", "uploadUrl": "https://s3.test/upload/nag.mp4", "headers": {"Content-Type": "video/mp4"}, "expiresAt": "2026-12-03T05:00:00.123Z"}"#
        case ("POST", let path) where path.hasSuffix("/complete"):
            #"{"id": "0199f2a4-0000-7000-8000-00000000000a", "role": "NAG", "caption": "Still?", "status": "PROCESSING", "failureReason": null, "thumbUrl": null, "videoUrl": null, "durationMs": null}"#
        case ("PUT", _):
            ""
        default:
            #"""
            {"id": "0199f2a4-6c1e-7d3a-9b2f-3c4d5e6f7a8b", "title": "Gym Yells", "description": "Lift.", "isExplicit": false,
             "status": "DRAFT", "ownerName": null, "submittedAt": null, "rejectionReason": null, "takenDown": false, "takedownReason": null,
             "clips": [
              {"id": "0199f2a4-0000-7000-8000-000000000001", "role": "START", "caption": "Up.", "status": "READY", "failureReason": null,
               "thumbUrl": "https://s3.test/t.jpg?s", "videoUrl": "https://s3.test/v.mp4?s", "durationMs": 4200},
              {"id": "0199f2a4-0000-7000-8000-000000000002", "role": "REMINDER", "caption": "Now.", "status": "READY", "failureReason": null,
               "thumbUrl": null, "videoUrl": null, "durationMs": 3000},
              {"id": "0199f2a4-0000-7000-8000-000000000003", "role": "NAG", "caption": "Still?", "status": "PROCESSING", "failureReason": null,
               "thumbUrl": null, "videoUrl": null, "durationMs": null}]}
            """#
        }
        let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    private static func read(_ stream: InputStream) -> Data {
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4096)
        while stream.hasBytesAvailable {
            let count = stream.read(&buffer, maxLength: buffer.count)
            if count <= 0 { break }
            data.append(buffer, count: count)
        }
        return data
    }
}
