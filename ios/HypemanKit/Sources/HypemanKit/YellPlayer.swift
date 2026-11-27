import AVFoundation
import Observation
import OSLog

/// Plays the clip for a role from the goal's motivator (see MotivatorLibrary.resolve). With no screen showing it, a video
/// just plays its sound, so the widget's DO IT yells too.
@MainActor
@Observable
public final class YellPlayer {
    public static let shared = YellPlayer()

    /// The DO IT screen shows this player's picture while a pack video plays.
    @ObservationIgnored public let player = AVPlayer()
    /// What's playing, or played last, so the screens show its caption and whose voice it is. With shuffle on, only
    /// this knows which motivator was picked.
    public private(set) var nowPlaying: ResolvedClip?
    /// False once the clip has finished, or was stopped by the app leaving the screen: the screens then offer a replay.
    public private(set) var isPlaying = false
    /// Changes when the picture has to be drawn again: after the app has been in the background, a video layer can come
    /// back black until it's attached afresh.
    public private(set) var redraws = 0

    @ObservationIgnored private var endObserver: (any NSObjectProtocol)?
    @ObservationIgnored private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "YellPlayer")

    /// @param motivatorID the goal's own motivator, if it has one
    public func play(_ role: ClipRole, motivatorID: String? = nil) {
        let clip = MotivatorLibrary.shared.resolve(role, goalMotivatorID: motivatorID)
        nowPlaying = clip
        isPlaying = false
        guard let url = clip.url else {
            log.error("No clip for \(role.rawValue)")
            return
        }
        guard startAudio(for: role) else { return }
        let item = AVPlayerItem(url: url)
        if let endObserver {
            NotificationCenter.default.removeObserver(endObserver)
        }
        endObserver = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.finished() }
        }
        player.replaceCurrentItem(with: item)
        player.play()
        isPlaying = true
    }

    /// Plays the last clip again from the start: the replay button.
    public func replay() {
        guard let role = nowPlaying?.role, player.currentItem != nil, startAudio(for: role) else { return }
        player.seek(to: .zero)
        player.play()
        isPlaying = true
    }

    /// For when the app comes back to the front. iOS pauses a video in the background, so a clip that stopped there is
    /// treated as finished, and the picture is redrawn on its first frame, ready to replay.
    public func cameBack() {
        guard player.currentItem != nil else { return }
        if player.rate == 0 {
            isPlaying = false
            player.seek(to: .zero)
        }
        redraws += 1
    }

    private func finished() {
        isPlaying = false
        // Back to the first frame, so the screen shows the clip rather than its last frame.
        player.seek(to: .zero)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func startAudio(for role: ClipRole) -> Bool {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, options: .duckOthers)
            try session.setActive(true)
            return true
        } catch {
            log.error("Could not start audio for \(role.rawValue): \(error)")
            return false
        }
    }
}
