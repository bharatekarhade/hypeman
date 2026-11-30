import AVFoundation
import HypemanKit
import Observation
import OSLog

/// Plays a pack's clips on its sheet in the store, one at a time, from their signed links. Separate from YellPlayer, so a
/// preview never changes what the DO IT screen shows.
@MainActor
@Observable
final class PreviewPlayer {
    @ObservationIgnored let player = AVPlayer()
    /// The clip playing now, or nil.
    private(set) var playing: ClipRole?

    @ObservationIgnored private var endObserver: (any NSObjectProtocol)?
    @ObservationIgnored private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "PreviewPlayer")

    func play(_ role: ClipRole, from url: URL) {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, options: .duckOthers)
            try session.setActive(true)
        } catch {
            log.error("Could not start audio for the preview: \(error)")
        }
        let item = AVPlayerItem(url: url)
        if let endObserver {
            NotificationCenter.default.removeObserver(endObserver)
        }
        endObserver = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.stop() }
        }
        player.replaceCurrentItem(with: item)
        player.play()
        playing = role
    }

    func stop() {
        player.pause()
        player.replaceCurrentItem(with: nil)
        playing = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}
