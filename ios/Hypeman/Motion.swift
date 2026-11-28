import HypemanKit
import SwiftUI

/// Hypeman's motion: quick and punchy, never floaty. With Reduce Motion on, things fade or simply appear instead of
/// moving, and nothing loops.
enum Motion {
    /// Lists, state changes and anything that just needs to look intentional.
    static let snappy = Animation.snappy(duration: 0.3)
    /// A stamp landing: fast in, one bounce.
    static let stamp = Animation.spring(response: 0.36, dampingFraction: 0.52)
    /// For Reduce Motion: a short fade instead of the move.
    static let fade = Animation.easeOut(duration: 0.2)
}

/// Big buttons sink a little while a finger is on them.
struct PressableStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.96 : 1)
            .opacity(configuration.isPressed ? 0.85 : 1)
            .animation(.snappy(duration: 0.18), value: configuration.isPressed)
    }
}

extension ButtonStyle where Self == PressableStyle {
    static var pressable: PressableStyle { PressableStyle() }
}

extension View {
    /// Lands like a rubber stamp: big and tilted, then down with a bounce.
    func stampIn(delay: Double = 0) -> some View {
        modifier(StampIn(delay: delay))
    }

    /// Wipes in from the leading edge, like tape being pulled across.
    func wipeIn(delay: Double = 0) -> some View {
        modifier(WipeIn(delay: delay))
    }

    /// Fades up from a little below.
    func riseIn(delay: Double = 0) -> some View {
        modifier(RiseIn(delay: delay))
    }

    /// A line drawn through, left to right, when a goal is checked off.
    func struckThrough(_ active: Bool, color: Color = Theme.ink) -> some View {
        modifier(StrikeLine(active: active, color: color))
    }
}

private struct StampIn: ViewModifier {
    let delay: Double
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var landed = false

    func body(content: Content) -> some View {
        let still = landed || reduceMotion
        return content
            .scaleEffect(still ? 1 : 1.7, anchor: .leading)
            .rotationEffect(.degrees(still ? 0 : -8), anchor: .leading)
            .opacity(landed ? 1 : 0)
            .onAppear {
                withAnimation((reduceMotion ? Motion.fade : Motion.stamp).delay(delay)) { landed = true }
            }
    }
}

private struct WipeIn: ViewModifier {
    let delay: Double
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var shown = false

    func body(content: Content) -> some View {
        content
            .mask {
                Rectangle().scaleEffect(x: shown || reduceMotion ? 1 : 0, anchor: .leading)
            }
            .opacity(shown ? 1 : 0)
            .onAppear {
                withAnimation((reduceMotion ? Motion.fade : .easeOut(duration: 0.35)).delay(delay)) { shown = true }
            }
    }
}

private struct RiseIn: ViewModifier {
    let delay: Double
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var shown = false

    func body(content: Content) -> some View {
        content
            .offset(y: shown || reduceMotion ? 0 : 14)
            .opacity(shown ? 1 : 0)
            .onAppear {
                withAnimation((reduceMotion ? Motion.fade : .snappy(duration: 0.35)).delay(delay)) { shown = true }
            }
    }
}

private struct StrikeLine: ViewModifier {
    let active: Bool
    let color: Color

    func body(content: Content) -> some View {
        content
            .overlay(alignment: .leading) {
                Capsule()
                    .fill(color)
                    .frame(height: 2.5)
                    .scaleEffect(x: active ? 1 : 0, anchor: .leading)
            }
            .opacity(active ? 0.55 : 1)
    }
}

/// The yell's line, punched in one word at a time. The words not shown yet are there but clear, so the text never
/// reflows as it fills in. VoiceOver reads the whole line.
struct PunchedCaption: View {
    let text: String
    var ink: Color = Theme.captionInk

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var shown = 0

    var body: some View {
        let words = text.split(separator: " ").map(String.init)
        words.indices.reduce(Text("")) { line, index in
            line + Text(words[index] + (index < words.count - 1 ? " " : ""))
                .foregroundStyle(index < shown ? ink : .clear)
        }
        .accessibilityLabel(text)
        .task(id: text) {
            guard !reduceMotion else {
                shown = words.count
                return
            }
            shown = 0
            // The first word waits for the screen to finish sliding in.
            for count in 1...max(words.count, 1) {
                try? await Task.sleep(for: .milliseconds(count == 1 ? 450 : 170))
                withAnimation(.easeOut(duration: 0.12)) { shown = count }
            }
        }
    }
}

/// A running clock since a moment, like Text(_:style: .timer), whose digits roll as they change.
struct RollingTimer: View {
    let since: Date

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(.periodic(from: since, by: 1)) { context in
            let seconds = max(0, Int(context.date.timeIntervalSince(since)))
            Text(Self.format(seconds))
                .contentTransition(reduceMotion ? .identity : .numericText(countsDown: false))
                .animation(reduceMotion ? nil : .snappy(duration: 0.25), value: seconds)
        }
    }

    /// 0:07, 12:41, 1:02:03.
    static func format(_ seconds: Int) -> String {
        let hours = seconds / 3600
        let minutes = seconds % 3600 / 60
        let rest = seconds % 60
        return hours > 0
            ? String(format: "%d:%02d:%02d", hours, minutes, rest)
            : String(format: "%d:%02d", minutes, rest)
    }
}

/// The hype figure on a voice without video, pumping its fist in time. Still with Reduce Motion.
struct PumpingFigure: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        if reduceMotion {
            HypeFigure(color: Theme.stageFigure, sparks: Theme.accent)
        } else {
            PhaseAnimator([0.0, 1.0]) { lift in
                HypeFigure(color: Theme.stageFigure, armLift: lift, sparks: Theme.accent)
                    .offset(y: lift == 1 ? -6 : 0)
            } animation: { lift in
                lift == 1 ? .spring(response: 0.22, dampingFraction: 0.5) : .easeInOut(duration: 0.38)
            }
        }
    }
}
