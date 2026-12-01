import HypemanKit
import SwiftUI

/// The full-screen moment after DO IT: the hype figure, the goal and a running timer until DONE.
struct DoItView: View {
    let goal: Goal
    let done: () -> Void
    let close: () -> Void

    var body: some View {
        GeometryReader { proxy in
            VStack(spacing: 0) {
                stage
                    .frame(height: (proxy.size.height + proxy.safeAreaInsets.top) * 0.6)
                VStack(alignment: .leading, spacing: 6) {
                    SectionLabel("NOW")
                    Text(goal.title)
                        .font(Theme.text(22, weight: .bold, relativeTo: .title2))
                    RollingTimer(since: goal.startedAt ?? .now)
                        .font(Theme.display(112))
                        .monospacedDigit()
                        .lineLimit(1)
                        .minimumScaleFactor(0.5)
                        .padding(.top, 4)
                    Spacer(minLength: 16)
                    Button(action: done) {
                        Text("DONE")
                            .font(Theme.display(28, relativeTo: .title2))
                            .kerning(1.7)
                            .frame(maxWidth: .infinity, minHeight: 64)
                            .background(Theme.accent, in: RoundedRectangle(cornerRadius: 16))
                            .foregroundStyle(Theme.onAccent)
                    }
                    .buttonStyle(.pressable)
                }
                .padding(EdgeInsets(top: 22, leading: 20, bottom: 12, trailing: 20))
            }
            .ignoresSafeArea(edges: .top)
        }
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
    }

    private var stage: some View {
        YellStage(yell: yell, fallbackCaption: "Get up. Do it. Now.", close: close)
    }

    /// The START clip YellPlayer is playing: with shuffle, only it knows whose voice was picked.
    private var yell: ResolvedClip? {
        YellPlayer.shared.nowPlaying.flatMap { $0.role == .start ? $0 : nil }
    }
}

/// The payoff after DONE: the big yellow "Done." and what's next.
struct DoneView: View {
    let goal: Goal
    let next: Goal?
    let doNext: (Goal) -> Void
    let close: () -> Void

    @State private var arrived = false

    var body: some View {
        VStack(spacing: 0) {
            if let video = congratsVideo {
                // The video takes whatever the band and the summary leave, so nothing is pushed off a small screen.
                YellStage(yell: video, fallbackCaption: congrats, showsCaption: false, close: close)
                    .frame(minHeight: 200, maxHeight: .infinity)
                    .ignoresSafeArea(edges: .top)
                doneBand
                summary
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                hypePanel
                summary
            }
        }
        .onAppear { arrived = true }
        .sensoryFeedback(.success, trigger: arrived)
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
    }

    /// The all-yellow top, for a voice whose congrats clip is only sound.
    private var hypePanel: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 12) {
                HypeFigure(color: Theme.accent, armRaised: false)
                    .frame(width: 40, height: 52)
                    .frame(width: 56, height: 56, alignment: .bottom)
                    .background(Theme.onAccent)
                    .clipShape(Circle())
                Text("Hypeman says")
                    .font(Theme.text(14, weight: .bold, relativeTo: .subheadline))
                Spacer(minLength: 12)
                CloseButton(background: Theme.onAccent, foreground: Theme.accent, action: close)
            }
            Spacer(minLength: 16)
            Text("DONE.")
                .font(Theme.display(150))
                .lineLimit(1)
                .minimumScaleFactor(0.5)
                .stampIn(delay: 0.1)
            Text("“\(congrats)”")
                .font(Theme.text(20, weight: .bold, relativeTo: .title3))
                .padding(.top, 10)
                .padding(.bottom, 28)
                .riseIn(delay: 0.4)
            HazardStripes(stripe: 14, first: Theme.onAccent, second: Theme.accent)
                .frame(height: 14)
                .wipeIn(delay: 0.3)
        }
        .padding(EdgeInsets(top: 64, leading: 24, bottom: 28, trailing: 24))
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(Theme.accent)
        .foregroundStyle(Theme.onAccent)
        .ignoresSafeArea(edges: .top)
        .layoutPriority(1)
    }

    /// Under a congrats video: the big DONE, the line and the stripes, as on the all-yellow screen.
    private var doneBand: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("DONE.")
                .font(Theme.display(110))
                .lineLimit(1)
                .minimumScaleFactor(0.5)
                .stampIn(delay: 0.1)
            Text("“\(congrats)”")
                .font(Theme.text(20, weight: .bold, relativeTo: .title3))
                .lineLimit(2)
                .padding(.top, 4)
                .padding(.bottom, 18)
                .riseIn(delay: 0.4)
            HazardStripes(stripe: 14, first: Theme.onAccent, second: Theme.accent)
                .frame(height: 14)
                .wipeIn(delay: 0.3)
        }
        .padding(EdgeInsets(top: 18, leading: 24, bottom: 22, trailing: 24))
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.accent)
        .foregroundStyle(Theme.onAccent)
    }

    private var summary: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 12) {
                Image(systemName: "checkmark")
                    .font(.system(size: 18, weight: .bold))
                    .accessibilityHidden(true)
                Text([goal.title, timeSpent].compactMap { $0 }.joined(separator: " · "))
                    .font(Theme.text(17, weight: .medium))
                    .strikethrough()
                    .foregroundStyle(Theme.muted)
            }
            if let next {
                VStack(alignment: .leading, spacing: 12) {
                    SectionLabel("NEXT UP")
                    Text(next.title)
                        .font(Theme.text(21, weight: .bold, relativeTo: .title3))
                    Button { doNext(next) } label: {
                        Text("DO IT")
                            .font(Theme.display(24, relativeTo: .title2))
                            .kerning(1.4)
                            .frame(maxWidth: .infinity, minHeight: 52)
                            .background(Theme.accent, in: RoundedRectangle(cornerRadius: 14))
                            .foregroundStyle(Theme.onAccent)
                    }
                    .buttonStyle(.pressable)
                }
                .padding(EdgeInsets(top: 16, leading: 18, bottom: 16, trailing: 18))
                .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18))
                .riseIn(delay: 0.55)
            }
            Spacer(minLength: 0)
            Button("Back to goals", action: close)
                .font(Theme.text(15, weight: .bold, relativeTo: .subheadline))
                .foregroundStyle(Theme.muted)
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
                .frame(maxWidth: .infinity)
        }
        .padding(EdgeInsets(top: 24, leading: 20, bottom: 8, trailing: 20))
    }

    /// The congrats clip, when the voice has it as a video.
    private var congratsVideo: ResolvedClip? {
        YellPlayer.shared.nowPlaying.flatMap { $0.role == .congrats && $0.isVideo ? $0 : nil }
    }

    private var congrats: String {
        YellPlayer.shared.nowPlaying.flatMap { $0.role == .congrats ? $0.caption : nil } ?? "That’s what I’m talking about."
    }

    /// "42 min" from DO IT to DONE, or nil when the goal was completed without being started.
    private var timeSpent: String? {
        guard let startedAt = goal.startedAt, let completedAt = goal.completedAt else { return nil }
        let minutes = max(1, Int((completedAt.timeIntervalSince(startedAt) / 60).rounded()))
        return minutes < 60 ? "\(minutes) min" : "\(minutes / 60) h \(minutes % 60) min"
    }
}
