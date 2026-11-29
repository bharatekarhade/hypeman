import AVFoundation
import HypemanKit
import SwiftUI

/// The top of the DO IT and DONE screens: the yell's video, or the hype figure for a voice without video, with its
/// caption and whose voice it is. Once the video has played it rests on its first frame with a button to play it again.
struct YellStage: View {
    /// What YellPlayer is playing for this screen, or nil before anything played.
    let yell: ResolvedClip?
    let fallbackCaption: String
    /// Off on DONE, which shows the line in its own yellow band.
    var showsCaption = true
    let close: () -> Void

    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ZStack(alignment: .bottom) {
            Theme.stage
            if yell?.isVideo == true {
                PlayerLayerView(player: YellPlayer.shared.player)
                    .id(YellPlayer.shared.redraws)
                    .accessibilityHidden(true)
                    .overlay {
                        if !YellPlayer.shared.isPlaying {
                            replayButton
                                .transition(reduceMotion ? .opacity : .scale(scale: 0.5).combined(with: .opacity))
                        }
                    }
                    .animation(reduceMotion ? Motion.fade : .spring(response: 0.3, dampingFraction: 0.6),
                               value: YellPlayer.shared.isPlaying)
            } else {
                PumpingFigure()
                    .frame(maxWidth: 260, maxHeight: 338)
                    .padding(.bottom, 64)
            }
            if showsCaption {
                PunchedCaption(text: (yell?.caption ?? fallbackCaption).uppercased())
                    .font(Theme.display(34))
                    .lineLimit(3)
                    .minimumScaleFactor(0.5)
                    .foregroundStyle(Theme.captionInk)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 16)
                    .background(Theme.captionBackground)
            }
        }
        .overlay(alignment: .top) {
            HStack {
                Text(yell?.motivatorTitle ?? "Default pack")
                    .lineLimit(1)
                    .font(Theme.text(12, weight: .bold, relativeTo: .caption))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(Theme.chip, in: Capsule())
                    .foregroundStyle(Theme.chipInk)
                Spacer()
                Button(action: close) {
                    Label("Close", systemImage: "xmark")
                        .labelStyle(.iconOnly)
                        .font(.system(size: 17, weight: .bold))
                        .frame(width: 44, height: 44)
                        .background(Color.black.opacity(0.6), in: .circle)
                        .foregroundStyle(Color.white)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 52)
        }
        .clipped()
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                YellPlayer.shared.cameBack()
            }
        }
    }

    private var replayButton: some View {
        Button(action: YellPlayer.shared.replay) {
            Label("Play the yell again", systemImage: "play.fill")
                .labelStyle(.iconOnly)
                .font(.system(size: 28, weight: .bold))
                .frame(width: 72, height: 72)
                .background(Color.black.opacity(0.6), in: .circle)
                .foregroundStyle(Color.white)
        }
    }
}

/// The yell's video, filling the stage. The picture comes from YellPlayer's player, which is already playing the clip.
private struct PlayerLayerView: UIViewRepresentable {
    let player: AVPlayer

    func makeUIView(context: Context) -> PlayerView {
        let view = PlayerView()
        view.playerLayer.videoGravity = .resizeAspectFill
        view.playerLayer.player = player
        return view
    }

    func updateUIView(_ view: PlayerView, context: Context) {
        view.playerLayer.player = player
    }

    final class PlayerView: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }
}
