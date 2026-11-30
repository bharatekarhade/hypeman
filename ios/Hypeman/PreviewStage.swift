import HypemanKit
import SwiftUI

/// The top of a pack's sheet: the chosen moment's still, its video once played, and its line. A clip kept for buyers
/// shows a lock instead of the play button.
struct PreviewStage: View {
    let role: ClipRole
    let caption: String
    let clip: PreviewClip?
    let player: PreviewPlayer

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        // A fixed-size stage with the picture laid over it, so a still that fills never stretches the stage.
        Theme.stage
            .frame(height: 340)
            .overlay {
                AsyncImage(url: clip?.thumbUrl) { image in
                    image.resizable().scaledToFill()
                } placeholder: {
                    Color.clear
                }
                .accessibilityHidden(true)
            }
            .overlay {
                if player.playing == role {
                    PlayerLayerView(player: player.player)
                        .accessibilityHidden(true)
                        .transition(.opacity)
                }
            }
            .overlay(alignment: .bottom) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(role.title.uppercased())
                        .font(Theme.text(12, weight: .bold, relativeTo: .caption))
                        .kerning(1.4)
                        .foregroundStyle(Theme.captionInk.opacity(0.8))
                    Text("“\(caption)”")
                        .font(Theme.display(26, relativeTo: .title2))
                        .lineLimit(2)
                        .minimumScaleFactor(0.6)
                        .foregroundStyle(Theme.captionInk)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(Theme.captionBackground)
            }
            .overlay {
                centerControl
                    .padding(.bottom, 60)
            }
            .clipShape(.rect(cornerRadius: 18))
            .animation(reduceMotion ? Motion.fade : Motion.snappy, value: player.playing)
    }

    @ViewBuilder
    private var centerControl: some View {
        if let videoUrl = clip?.videoUrl, player.playing != role {
            Button {
                player.play(role, from: videoUrl)
            } label: {
                Label("Play the \(role.title.lowercased()) clip", systemImage: "play.fill")
                    .labelStyle(.iconOnly)
                    .font(.system(size: 28, weight: .bold))
                    .frame(width: 72, height: 72)
                    .background(Color.black.opacity(0.6), in: .circle)
                    .foregroundStyle(Color.white)
            }
            .transition(reduceMotion ? .opacity : .scale(scale: 0.5).combined(with: .opacity))
        } else if clip != nil, clip?.videoUrl == nil {
            Label("Buy the pack to watch this one", systemImage: "lock.fill")
                .font(Theme.text(14, weight: .bold, relativeTo: .subheadline))
                .padding(.horizontal, 14)
                .frame(minHeight: 40)
                .background(Color.black.opacity(0.6), in: .capsule)
                .foregroundStyle(Color.white)
        }
    }
}
