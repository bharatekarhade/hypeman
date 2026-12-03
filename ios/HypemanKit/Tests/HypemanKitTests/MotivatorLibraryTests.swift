import AVFoundation
import Foundation
import Testing
@testable import HypemanKit

/// Voices on the phone: packs from the catalog against a stub network, saved yells, the user's recordings, and which clip
/// plays. The stub answers from the URL alone, so tests can run in parallel: a video's bytes are its file name, and any
/// path containing "missing" is a 404.
struct MotivatorLibraryTests {
    let root: URL
    let suite = "MotivatorLibraryTests-\(UUID().uuidString)"
    let library: MotivatorLibrary
    let session: URLSession

    init() {
        // A space, like the phone's "Application Support" when there's no App Group, so file paths must not be
        // percent-encoded.
        root = FileManager.default.temporaryDirectory.appending(path: "Motivator Library Tests-\(UUID().uuidString)")
        library = MotivatorLibrary(root: root, defaultsSuite: suite)
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [StubServer.self]
        session = URLSession(configuration: configuration)
    }

    @Test func atFirstThereIsOnlyTheBuiltInVoice() {
        let start = library.resolve(.start, goalMotivatorID: nil)

        #expect(library.all.map(\.id) == [Motivator.builtInID])
        #expect(library.defaultID == Motivator.builtInID)
        #expect(start.caption == "Get up. Do it. Now.")
        #expect(start.url?.lastPathComponent == "start.m4a")
        #expect(!start.isVideo)
        #expect(start.soundName == nil)
    }

    @Test func installingAPackAddsItWithoutChangingTheDefault() async throws {
        let pack = catalogPack()

        let voice = try await library.install(pack, media: media(for: pack), session: session)

        #expect(library.all.map(\.id) == [Motivator.builtInID, voice.id])
        #expect(library.defaultID == Motivator.builtInID)
        #expect(voice.title == "Leg Day")
        #expect(voice.clips.map(\.role) == ClipRole.allCases)
        #expect(library.hasPack(pack.id))
        let startClip = try #require(voice.clip(for: .start))
        let start = try #require(library.url(of: startClip, in: voice))
        #expect(try String(contentsOf: start, encoding: .utf8) == "source-start.mp4")
        #expect(voice.clip(for: .reminder)?.fileName == "reminder.mov")
    }

    @Test func installingAPackAgainReplacesIt() async throws {
        let pack = catalogPack()
        _ = try await library.install(pack, media: media(for: pack), session: session)

        let voice = try await library.install(pack, media: media(for: pack), session: session)

        #expect(library.all.map(\.id) == [Motivator.builtInID, voice.id])
        #expect(library.resolve(.start, goalMotivatorID: voice.id).url != nil)
    }

    @Test func anEditedPackIsOutdatedUntilItsDownloadedAgain() async throws {
        var pack = catalogPack()
        _ = try await library.install(pack, media: media(for: pack), session: session)
        #expect(library.outdated([pack]).isEmpty)

        pack.contentVersion = 2
        #expect(library.outdated([pack]).map(\.id) == [pack.id])
        #expect(library.outdated([catalogPack()]).isEmpty, "a pack that isn't installed isn't outdated")

        let updated = try await library.install(pack, media: media(for: pack), session: session)

        #expect(library.outdated([pack]).isEmpty)
        #expect(updated.contentVersion == 2)
        #expect(library.defaultID == Motivator.builtInID, "an update doesn't change the voice in use")
        let sounds = try FileManager.default.contentsOfDirectory(atPath: root.appending(path: "Library/Sounds").path(percentEncoded: false))
        let id = pack.id.uuidString.lowercased()
        #expect(Set(sounds) == ["hypeman-\(id)-v2-reminder.caf", "hypeman-\(id)-v2-nag.caf"], "new names, and the old sounds gone")
    }

    @Test func aPacksAlarmsBecomeNotificationSounds() async throws {
        let pack = catalogPack()
        let voice = try await library.install(pack, media: media(for: pack), session: session)
        library.defaultID = voice.id

        let reminder = try #require(library.resolve(.reminder, goalMotivatorID: nil).soundName)

        #expect(reminder == "hypeman-\(pack.id.uuidString.lowercased())-reminder.caf")
        #expect(try String(contentsOf: root.appending(path: "Library/Sounds/\(reminder)"), encoding: .utf8) == "alarm-reminder.caf")
        #expect(library.resolve(.nag, goalMotivatorID: nil).soundName != nil)
        #expect(library.resolve(.start, goalMotivatorID: nil).soundName == nil, "only reminders and nags are notifications")
        #expect(library.resolve(.start, goalMotivatorID: nil).isVideo)
    }

    @Test func severalPacksStayDownloaded() async throws {
        let first = catalogPack()
        let second = catalogPack(title: "Study Buddy")
        try await library.install(first, media: media(for: first), session: session)
        try await library.install(second, media: media(for: second), session: session)

        #expect(Set(library.all.map(\.title)) == ["Default pack", "Leg Day", "Study Buddy"])
        let sounds = try FileManager.default.contentsOfDirectory(atPath: root.appending(path: "Library/Sounds").path(percentEncoded: false))
        #expect(sounds.count == 4)
    }

    @Test func removingTheDefaultGoesBackToTheBuiltInVoiceAndDropsItsSounds() async throws {
        let pack = catalogPack()
        let voice = try await library.install(pack, media: media(for: pack), session: session)
        library.defaultID = voice.id

        try library.remove(voice.id)

        #expect(library.defaultID == Motivator.builtInID)
        #expect(library.all.map(\.id) == [Motivator.builtInID])
        #expect(try FileManager.default.contentsOfDirectory(atPath: root.appending(path: "Library/Sounds").path(percentEncoded: false)).isEmpty)
    }

    @Test func aFailedDownloadAddsNothing() async throws {
        let pack = catalogPack(title: "Broken")

        await #expect(throws: APIError.self) {
            try await library.install(pack, media: media(for: pack, missing: .nag), session: session)
        }

        #expect(library.all.map(\.id) == [Motivator.builtInID])
    }

    @Test func aPackMissingARoleIsRefused() async throws {
        let pack = catalogPack()

        await #expect(throws: APIError.self) {
            try await library.install(pack, media: Array(media(for: pack).dropLast()), session: session)
        }
        #expect(!library.hasPack(pack.id))
    }

    @Test func aGoalUsesItsOwnVoiceWhileItExists() async throws {
        let pack = catalogPack()
        let voice = try await library.install(pack, media: media(for: pack), session: session)

        #expect(library.resolve(.start, goalMotivatorID: voice.id).motivatorID == voice.id)
        #expect(library.resolve(.start, goalMotivatorID: "pack:gone").motivatorID == Motivator.builtInID)
    }

    @Test func yourOwnRecordingMakesItsSounds() throws {
        let voice = try library.saveRecording(title: "Me", clips: [
            (role: .nag, caption: "Move!", audio: try recording()),
            (role: .start, caption: "Go!", audio: try recording()),
        ])
        library.defaultID = voice.id

        let nag = library.resolve(.nag, goalMotivatorID: nil)

        #expect(voice.clips.map(\.role) == [.start, .nag])
        #expect(nag.motivatorID == voice.id)
        #expect(nag.caption == "Move!")
        let soundName = try #require(nag.soundName)
        let sound = try AVAudioFile(forReading: root.appending(path: "Library/Sounds/\(soundName)"))
        #expect(sound.fileFormat.streamDescription.pointee.mFormatID == kAudioFormatLinearPCM)
        #expect(library.resolve(.reminder, goalMotivatorID: nil).motivatorID == Motivator.builtInID, "no REMINDER recorded")
    }

    @Test func shufflePicksFromVoicesWithThatClip() async throws {
        let pack = catalogPack()
        let voice = try await library.install(pack, media: media(for: pack), session: session)
        library.shuffle = true
        var offered: [String] = []

        let picked = library.resolve(.start, goalMotivatorID: nil) { voices in
            offered = voices.map(\.id)
            return voices.last
        }

        #expect(offered == [Motivator.builtInID, voice.id])
        #expect(picked.motivatorID == voice.id)
    }

    @Test func theOldActivePackMovesIntoTheLibrary() throws {
        let packID = UUID()
        let legacy = root.appending(path: "ActivePack")
        try FileManager.default.createDirectory(at: legacy, withIntermediateDirectories: true)
        try Data("video".utf8).write(to: legacy.appending(path: "start.mp4"))
        try Data("""
            {"id": "\(packID.uuidString)", "title": "Coach", "clips": [{"role": "START", "caption": "Go.", "fileName": "start.mp4"}]}
            """.utf8).write(to: legacy.appending(path: "pack.json"))

        library.migrateActivePack()

        #expect(library.defaultID == MotivatorLibrary.packID(packID))
        #expect(!FileManager.default.fileExists(atPath: legacy.path(percentEncoded: false)))
        let start = library.resolve(.start, goalMotivatorID: nil)
        #expect(start.caption == "Go.")
        let url = try #require(start.url)
        #expect(try String(contentsOf: url, encoding: .utf8) == "video")
    }

    @Test func theCatalogDecodesTheServersJSON() async throws {
        let api = HypemanAPI(baseURL: URL(string: "https://api.test")!, session: session)

        let packs = try await api.catalog()

        #expect(packs.map(\.title) == ["Leg Day"])
        #expect(packs.first?.isExplicit == true)
        #expect(packs.first?.clips.map(\.role) == ClipRole.allCases)
        #expect(packs.first?.ownerName == "Sam")
        #expect(packs.first?.isFeatured == false)
    }

    @Test func aPhoneLearnsWhichOfItsPacksWereTakenDown() async throws {
        let api = HypemanAPI(baseURL: URL(string: "https://api.test")!, session: session)

        let takenDown = try await api.takenDown([UUID(uuidString: "0199f2a4-6c1e-7d3a-9b2f-3c4d5e6f7a8b")!, UUID()])

        #expect(takenDown == [UUID(uuidString: "0199f2a4-6c1e-7d3a-9b2f-3c4d5e6f7a8b")!])
    }

    @Test func aStorePacksIdComesBackFromItsVoice() {
        let pack = UUID()

        #expect(MotivatorLibrary.packUUID(of: MotivatorLibrary.packID(pack)) == pack)
        #expect(MotivatorLibrary.packUUID(of: "mine:abc") == nil)
        #expect(MotivatorLibrary.packUUID(of: Motivator.builtInID) == nil)
    }

    @Test func aPreviewDecodesWithItsLockedClips() async throws {
        let api = HypemanAPI(baseURL: URL(string: "https://api.test")!, session: session)

        let clips = try await api.preview(of: UUID())

        #expect(clips.map(\.role) == ClipRole.allCases)
        #expect(clips.allSatisfy { $0.thumbUrl != nil })
        #expect(clips.map { $0.videoUrl != nil } == [true, false, false, false])
    }

    @Test func serverErrorsCarryTheirCodeAndMessage() async throws {
        let api = HypemanAPI(baseURL: URL(string: "https://api.test")!, session: session)

        await #expect(throws: APIError(code: "PACK_NOT_PURCHASED", message: "Buy this pack to download it.", requestId: "req-1")) {
            try await api.media(for: UUID(), accessToken: "token")
        }
    }

    /// Half a second of AAC, like YellRecorder writes.
    private func recording() throws -> URL {
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let url = root.appending(path: "rec-\(UUID().uuidString).m4a")
        let format = AVAudioFormat(standardFormatWithSampleRate: 44_100, channels: 1)!
        let file = try AVAudioFile(forWriting: url, settings: [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44_100,
                                                               AVNumberOfChannelsKey: 1])
        let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 22_050)!
        buffer.frameLength = 22_050
        for frame in 0..<Int(buffer.frameLength) {
            buffer.floatChannelData![0][frame] = sin(Float(frame) * 0.06) * 0.5
        }
        try file.write(from: buffer)
        return url
    }

    private func catalogPack(title: String = "Leg Day") -> CatalogPack {
        CatalogPack(id: UUID(), slug: title.lowercased(), title: title, description: "Yells", isExplicit: false, isFree: true,
                    clips: ClipRole.allCases.map { CatalogClip(role: $0, caption: "Line for \($0.rawValue)") })
    }

    /// REMINDER is a .mov, as an upload from the Photos library would be.
    private func media(for pack: CatalogPack, missing: ClipRole? = nil) -> [ClipMedia] {
        ClipRole.allCases.map { role in
            let name = role.rawValue.lowercased()
            let file = role == missing ? "missing.mp4" : "source-\(name).\(role == .reminder ? "mov" : "mp4")"
            return ClipMedia(role: role, caption: "Line for \(role.rawValue)",
                             videoUrl: URL(string: "https://s3.test/packs/\(pack.id)/\(name)/\(file)?X-Amz-Signature=abc")!,
                             alarmUrl: URL(string: "https://s3.test/packs/\(pack.id)/\(name)/alarm-\(name).caf?X-Amz-Signature=abc")!)
        }
    }
}

private final class StubServer: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        let url = request.url!
        let (status, body): (Int, String) = switch url.path() {
        case let path where path.contains("missing"):
            (404, "")
        case "/v1/packs/taken-down":
            (200, #"{"takenDown": ["0199f2a4-6c1e-7d3a-9b2f-3c4d5e6f7a8b"]}"#)
        case let path where path.hasSuffix("/preview"):
            (200, #"""
            {"clips": [
              {"role": "START", "caption": "Up.", "thumbUrl": "https://s3.test/start/thumb.jpg?s", "videoUrl": "https://s3.test/start/video.mp4?s"},
              {"role": "REMINDER", "caption": "Now.", "thumbUrl": "https://s3.test/reminder/thumb.jpg?s", "videoUrl": null},
              {"role": "NAG", "caption": "Still?", "thumbUrl": "https://s3.test/nag/thumb.jpg?s", "videoUrl": null},
              {"role": "CONGRATS", "caption": "Yes!", "thumbUrl": "https://s3.test/congrats/thumb.jpg?s", "videoUrl": null}]}
            """#)
        case let path where path.hasSuffix("/media"):
            (402, #"{"code": "PACK_NOT_PURCHASED", "message": "Buy this pack to download it.", "requestId": "req-1"}"#)
        case "/v1/packs":
            (200, #"""
            [{"id": "0199f2a4-6c1e-7d3a-9b2f-3c4d5e6f7a8b", "slug": "leg-day", "title": "Leg Day", "description": "Yells",
              "isExplicit": true, "isFree": true, "ownerName": "Sam", "featured": false, "clips": [
                {"role": "START", "caption": "Up."}, {"role": "REMINDER", "caption": "Now."},
                {"role": "NAG", "caption": "Still?"}, {"role": "CONGRATS", "caption": "Yes!"}]}]
            """#)
        default:
            (200, url.lastPathComponent)
        }
        let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}
