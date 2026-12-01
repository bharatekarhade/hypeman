import HypemanKit
import SwiftUI

/// One of a pack's four moments on its sheet: a still, when it plays and its line. Tapping it shows it on the stage.
struct PackMomentRow: View {
    let role: ClipRole
    let caption: String
    let clip: PreviewClip?
    let isSelected: Bool
    let select: () -> Void

    var body: some View {
        Button(action: select) {
            HStack(spacing: 14) {
                AsyncImage(url: clip?.thumbUrl) { image in
                    image.resizable().scaledToFill()
                } placeholder: {
                    // Visible against the row while the still loads, or if it can't.
                    Theme.line.overlay {
                        Image(systemName: "film")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(Theme.muted)
                    }
                }
                .frame(width: 54, height: 72)
                .clipShape(.rect(cornerRadius: 10))
                .overlay(alignment: .bottomTrailing) {
                    Image(systemName: clip?.videoUrl == nil && clip != nil ? "lock.fill" : "play.fill")
                        .font(.system(size: 10, weight: .bold))
                        .padding(5)
                        .background(Color.black.opacity(0.6), in: .circle)
                        .foregroundStyle(Color.white)
                        .padding(4)
                        .opacity(clip == nil ? 0 : 1)
                }
                .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 3) {
                    Text(role.title.uppercased())
                        .font(Theme.text(13, weight: .bold, relativeTo: .footnote))
                        .kerning(1.3)
                    Text(role.whenItPlays)
                        .font(Theme.text(13, relativeTo: .footnote))
                        .foregroundStyle(Theme.muted)
                    Text("“\(caption)”")
                        .font(Theme.text(15, weight: .semibold, relativeTo: .subheadline))
                        .lineLimit(2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(10)
            .background(Theme.surface, in: .rect(cornerRadius: 14))
            .overlay {
                RoundedRectangle(cornerRadius: 14).stroke(isSelected ? Theme.accent : .clear, lineWidth: 2)
            }
            .contentShape(.rect)
        }
        .buttonStyle(.pressable)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityHint(clip?.videoUrl == nil && clip != nil ? "Locked until you buy the pack" : "Shows it above")
    }
}
