import AVFoundation
import AVKit
import HypemanKit
import OSLog
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// One clip of a pack the user is making: film it, or pick a video or sound from Photos or Files, choose the part to
/// keep (up to 15 seconds), say its line, and upload. The server cuts and processes it; the editor shows it once ready.
struct ClipUploadSheet: View {
    let packID: UUID
    let role: ClipRole
    let onUploaded: () -> Void

    @State private var caption: String
    @State private var source: PickedSource?
    @State private var photo: PhotosPickerItem?
    @State private var showCamera = false
    @State private var showFiles = false
    @State private var loading = false
    @State private var startSeconds = 0.0
    @State private var lengthSeconds = 15.0
    @State private var progress: Double?
    @State private var failure: String?
    @State private var preview = TrimPreview()
    @Environment(\.dismiss) private var dismiss
    @FocusState private var typing: Bool

    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "ClipUploadSheet")

    init(packID: UUID, role: ClipRole, caption: String, onUploaded: @escaping () -> Void) {
        self.packID = packID
        self.role = role
        self.onUploaded = onUploaded
        _caption = State(initialValue: caption)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(role.title.uppercased())
                            .font(Theme.display(36))
                            .accessibilityAddTraits(.isHeader)
                        Text(role.hint)
                            .font(Theme.text(14, relativeTo: .footnote))
                            .foregroundStyle(Theme.muted)
                    }
                    Spacer(minLength: 12)
                    CloseButton()
                }
                if let source {
                    trimmer(source)
                    lineField
                    uploadButton(source)
                } else if loading {
                    ProgressView("Getting the video…")
                        .frame(maxWidth: .infinity, minHeight: 160)
                } else {
                    sources
                }
                if let failure {
                    Text(failure)
                        .font(Theme.text(14, weight: .medium, relativeTo: .footnote))
                        .foregroundStyle(Color.red)
                }
            }
            .padding(EdgeInsets(top: 24, leading: 20, bottom: 32, trailing: 20))
        }
        .scrollDismissesKeyboard(.immediately)
        .onBlankTap { typing = false }
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
        .interactiveDismissDisabled(progress != nil)
        .onChange(of: photo) { _, item in
            guard let item else { return }
            Task { await load(from: item) }
        }
        .fileImporter(isPresented: $showFiles, allowedContentTypes: [.movie, .audio]) { result in
            Task { await load(from: result) }
        }
        .fullScreenCover(isPresented: $showCamera) {
            CameraPicker { url in
                showCamera = false
                if let url {
                    Task { await use(url) }
                }
            }
            .ignoresSafeArea()
        }
        .onDisappear { preview.stop() }
    }

    // MARK: Picking

    private var sources: some View {
        VStack(spacing: 10) {
            if UIImagePickerController.isSourceTypeAvailable(.camera) {
                sourceButton("Film it", systemImage: "video.fill") { showCamera = true }
            }
            PhotosPicker(selection: $photo, matching: .videos, preferredItemEncoding: .compatible) {
                SourceLabel(title: "From Photos", systemImage: "photo.on.rectangle")
            }
            .buttonStyle(.plain)
            sourceButton("From Files (video or sound)", systemImage: "folder") { showFiles = true }
            Text("Up to 3 minutes and 150 MB. You pick the 15 seconds to keep next.")
                .font(Theme.text(13, relativeTo: .footnote))
                .foregroundStyle(Theme.muted)
        }
    }

    private func sourceButton(_ title: String, systemImage: String, action: @escaping () -> Void) -> some View {
        Button(action: action) { SourceLabel(title: title, systemImage: systemImage) }
            .buttonStyle(.plain)
    }

    private func load(from item: PhotosPickerItem) async {
        loading = true
        defer { loading = false }
        do {
            guard let movie = try await item.loadTransferable(type: PickedMovie.self) else { throw PickError.unreadable }
            await use(movie.url)
        } catch {
            log.error("Could not load the video from Photos: \(error)")
            failure = "Couldn’t get that video. Try another."
        }
    }

    private func load(from result: Result<URL, Error>) async {
        do {
            let picked = try result.get()
            let scoped = picked.startAccessingSecurityScopedResource()
            defer { if scoped { picked.stopAccessingSecurityScopedResource() } }
            let copy = FileManager.default.temporaryDirectory.appending(path: "\(UUID().uuidString).\(picked.pathExtension)")
            try FileManager.default.copyItem(at: picked, to: copy)
            await use(copy)
        } catch {
            log.error("Could not read the file: \(error)")
            failure = "Couldn’t open that file. Try another."
        }
    }

    /// Checks a picked file against the limits, then shows it for trimming.
    private func use(_ file: URL) async {
        failure = nil
        guard let contentType = ClipSource.contentType(for: file) else {
            failure = "That kind of file won’t work. Use a video (MP4 or MOV) or a sound (M4A, MP3, WAV or AAC)."
            return
        }
        let size = (try? FileManager.default.attributesOfItem(atPath: file.path(percentEncoded: false))[.size] as? Int64) ?? 0
        guard size <= ClipSource.maxBytes else {
            failure = "That file is over 150 MB. Pick a shorter one."
            return
        }
        let asset = AVURLAsset(url: file)
        guard let duration = try? await asset.load(.duration).seconds, duration > 0.3 else {
            failure = "Couldn’t play that file. Try another."
            return
        }
        guard duration <= ClipSource.maxDurationSeconds + 0.5 else {
            failure = "That’s over 3 minutes. Pick a shorter one, or trim it in Photos first."
            return
        }
        let hasPicture = (try? await asset.loadTracks(withMediaType: .video).isEmpty == false) ?? false
        let picked = PickedSource(file: file, contentType: contentType, duration: duration, hasPicture: hasPicture)
        startSeconds = 0
        lengthSeconds = min(Double(ClipTrim.maxLengthMs) / 1000, duration)
        source = picked
        preview.load(file)
        preview.loop(from: startSeconds, length: lengthSeconds)
    }

    // MARK: Trimming

    private func trimmer(_ source: PickedSource) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            ZStack {
                if source.hasPicture {
                    PlayerLayerView(player: preview.player)
                } else {
                    Theme.stage
                    Image(systemName: "waveform")
                        .font(.system(size: 44, weight: .bold))
                        .foregroundStyle(Theme.accent)
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: 360)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .accessibilityHidden(true)
            if !source.hasPicture {
                Text("A sound on its own plays over the pack’s still.")
                    .font(Theme.text(13, relativeTo: .footnote))
                    .foregroundStyle(Theme.muted)
            }
            if source.duration > 1 {
                trimSlider("Starts at", value: $startSeconds, range: 0...max(0.01, source.duration - lengthSeconds))
                trimSlider("Length", value: $lengthSeconds, range: min(1, source.duration)...min(Double(ClipTrim.maxLengthMs) / 1000, source.duration))
            }
            HStack {
                Text("Keeping \(seconds(startSeconds))–\(seconds(startSeconds + lengthSeconds))")
                    .font(Theme.text(14, weight: .semibold, relativeTo: .footnote))
                Spacer()
                Button("Pick another") {
                    preview.stop()
                    self.source = nil
                    photo = nil
                }
                .font(Theme.text(14, weight: .bold, relativeTo: .footnote))
                .foregroundStyle(Theme.ink)
                .underline()
                .frame(minHeight: 44)
            }
        }
        .onChange(of: startSeconds) { preview.loop(from: startSeconds, length: lengthSeconds) }
        .onChange(of: lengthSeconds) {
            startSeconds = min(startSeconds, max(0, source.duration - lengthSeconds))
            preview.loop(from: startSeconds, length: lengthSeconds)
        }
    }

    private func trimSlider(_ title: String, value: Binding<Double>, range: ClosedRange<Double>) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(title)
                    .font(Theme.text(13, weight: .bold, relativeTo: .footnote))
                    .foregroundStyle(Theme.muted)
                Spacer()
                Text(seconds(value.wrappedValue))
                    .font(Theme.text(13, weight: .bold, relativeTo: .footnote))
                    .monospacedDigit()
            }
            Slider(value: value, in: range, step: 0.1)
                .tint(Theme.accent)
                .accessibilityLabel(title)
                .accessibilityValue(seconds(value.wrappedValue))
        }
    }

    private func seconds(_ value: Double) -> String {
        value >= 60 ? String(format: "%d:%04.1f", Int(value) / 60, value.truncatingRemainder(dividingBy: 60)) : String(format: "%.1f s", value)
    }

    // MARK: The line, and upload

    private var lineField: some View {
        VStack(alignment: .leading, spacing: 6) {
            SectionLabel("THE LINE")
            TextField("What the clip says, word for word", text: $caption, axis: .vertical)
                .focused($typing)
                .lineLimit(1...3)
                .font(Theme.text(17, weight: .semibold))
                .padding(14)
                .background(Theme.surface, in: RoundedRectangle(cornerRadius: 12))
                .onChange(of: caption) { _, new in if new.count > 120 { caption = String(new.prefix(120)) } }
        }
    }

    private func uploadButton(_ source: PickedSource) -> some View {
        let ready = !caption.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && progress == nil
        return VStack(spacing: 8) {
            Button { upload(source) } label: {
                Text(progress == nil ? "UPLOAD" : "UPLOADING \(Int((progress ?? 0) * 100))%")
                    .font(Theme.display(22, relativeTo: .headline))
                    .kerning(1.3)
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .background(Theme.accent, in: RoundedRectangle(cornerRadius: 14))
                    .foregroundStyle(Theme.onAccent)
            }
            .buttonStyle(.pressable)
            .disabled(!ready)
            .opacity(ready || progress != nil ? 1 : 0.5)
            if let progress {
                ProgressView(value: progress)
                    .tint(Theme.accent)
            }
        }
    }

    private func upload(_ source: PickedSource) {
        typing = false
        failure = nil
        progress = 0
        preview.stop()
        let trim = ClipTrim(startMs: Int((startSeconds * 1000).rounded()),
                            endMs: Int(((startSeconds + lengthSeconds) * 1000).rounded()))
        Task {
            do {
                try await PackMaker.shared.upload(source.file, contentType: source.contentType, role: role, caption: caption,
                                                  trim: trim, to: packID) { fraction in
                    Task { @MainActor in progress = fraction }
                }
                try? FileManager.default.removeItem(at: source.file)
                onUploaded()
                dismiss()
            } catch {
                log.error("Could not upload the \(role.rawValue) clip: \(error)")
                progress = nil
                failure = (error as? APIError).flatMap { $0.code.hasPrefix("HTTP_") ? nil : $0.message }
                    ?? "The upload didn’t go through. Check your connection and try again."
                preview.loop(from: startSeconds, length: lengthSeconds)
            }
        }
    }

    private enum PickError: Error {
        case unreadable
    }
}

/// One way to get a clip: film it, Photos or Files.
private struct SourceLabel: View {
    let title: String
    let systemImage: String

    var body: some View {
        Label(title, systemImage: systemImage)
            .font(Theme.text(17, weight: .bold))
            .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
            .padding(.horizontal, 16)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
            .contentShape(.rect)
    }
}

/// A file picked for a clip, copied somewhere the app can read it.
private struct PickedSource {
    let file: URL
    let contentType: String
    let duration: Double
    /// False for a sound on its own.
    let hasPicture: Bool
}

/// Plays the part being kept, over and over, so trimming is by ear and eye.
@MainActor
@Observable
private final class TrimPreview {
    @ObservationIgnored let player = AVPlayer()
    @ObservationIgnored private var observer: Any?
    @ObservationIgnored private var start = CMTime.zero
    @ObservationIgnored private var end = CMTime.zero

    func load(_ file: URL) {
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        player.replaceCurrentItem(with: AVPlayerItem(url: file))
        if observer == nil {
            observer = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 10), queue: .main) { [weak self] time in
                MainActor.assumeIsolated {
                    guard let self, self.end > .zero, time >= self.end else { return }
                    self.player.seek(to: self.start, toleranceBefore: .zero, toleranceAfter: .zero)
                }
            }
        }
    }

    func loop(from startSeconds: Double, length: Double) {
        start = CMTime(seconds: startSeconds, preferredTimescale: 600)
        end = CMTime(seconds: startSeconds + length, preferredTimescale: 600)
        player.seek(to: start, toleranceBefore: .zero, toleranceAfter: .zero)
        player.play()
    }

    func stop() {
        player.pause()
    }
}

/// A video from Photos, copied out to a file of our own.
private struct PickedMovie: Transferable {
    let url: URL

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(contentType: .movie) { movie in
            SentTransferredFile(movie.url)
        } importing: { received in
            let ext = received.file.pathExtension.isEmpty ? "mov" : received.file.pathExtension
            let copy = FileManager.default.temporaryDirectory.appending(path: "\(UUID().uuidString).\(ext)")
            try FileManager.default.copyItem(at: received.file, to: copy)
            return Self(url: copy)
        }
    }
}

/// The camera, filming one clip (up to 3 minutes). Hands back the recording, or nil if they cancelled.
private struct CameraPicker: UIViewControllerRepresentable {
    let done: (URL?) -> Void

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.mediaTypes = [UTType.movie.identifier]
        picker.cameraCaptureMode = .video
        picker.cameraDevice = .front
        picker.videoMaximumDuration = ClipSource.maxDurationSeconds
        picker.videoQuality = .typeHigh
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ picker: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator {
        Coordinator(done: done)
    }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let done: (URL?) -> Void

        init(done: @escaping (URL?) -> Void) {
            self.done = done
        }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            guard let recorded = info[.mediaURL] as? URL else { return done(nil) }
            let copy = FileManager.default.temporaryDirectory.appending(path: "\(UUID().uuidString).\(recorded.pathExtension.isEmpty ? "mov" : recorded.pathExtension)")
            do {
                try FileManager.default.copyItem(at: recorded, to: copy)
                done(copy)
            } catch {
                done(nil)
            }
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            done(nil)
        }
    }
}
