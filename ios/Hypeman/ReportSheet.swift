import HypemanKit
import SwiftUI

/// Reporting a community pack: a reason and, if they like, a note. Works signed out; the review queue gets it either way.
struct ReportSheet: View {
    let pack: CatalogPack

    @Environment(\.dismiss) private var dismiss
    @State private var reason: ReportReason?
    @State private var note = ""
    @State private var sending = false
    @State private var sent = false
    @State private var failure: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack(alignment: .top) {
                    Text("REPORT")
                        .font(Theme.display(36))
                        .accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 12)
                    CloseButton()
                }
                Text("“\(pack.title)”\(pack.ownerName.map { " by \($0)" } ?? "")")
                    .font(Theme.text(16, weight: .semibold))
                    .foregroundStyle(Theme.muted)
                if sent {
                    Text("Thanks. Every report is looked at, and packs that break the rules come down.")
                        .font(Theme.text(16, relativeTo: .body))
                    Button(action: close) {
                        Text("DONE")
                            .font(Theme.display(22, relativeTo: .headline))
                            .frame(maxWidth: .infinity, minHeight: 52)
                            .background(Theme.accent, in: .rect(cornerRadius: 14))
                            .foregroundStyle(Theme.onAccent)
                    }
                    .buttonStyle(.pressable)
                } else {
                    VStack(spacing: 8) {
                        ForEach(ReportReason.allCases, id: \.self) { choice in
                            ReasonRow(reason: choice, isSelected: reason == choice) { reason = choice }
                        }
                    }
                    TextField("Anything that helps (optional)", text: $note, axis: .vertical)
                        .lineLimit(3...6)
                        .font(Theme.text(16))
                        .padding(14)
                        .background(Theme.surface, in: .rect(cornerRadius: 12))
                    if let failure {
                        Text(failure)
                            .font(Theme.text(14, weight: .medium, relativeTo: .footnote))
                            .foregroundStyle(Color.red)
                    }
                    Button(action: send) {
                        Text(sending ? "SENDING…" : "SEND REPORT")
                            .font(Theme.display(22, relativeTo: .headline))
                            .frame(maxWidth: .infinity, minHeight: 52)
                            .background(Theme.accent, in: .rect(cornerRadius: 14))
                            .foregroundStyle(Theme.onAccent)
                    }
                    .buttonStyle(.pressable)
                    .disabled(reason == nil || sending)
                    .opacity(reason == nil ? 0.5 : 1)
                }
            }
            .padding(EdgeInsets(top: 24, leading: 20, bottom: 24, trailing: 20))
        }
        .scrollDismissesKeyboard(.immediately)
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
        .presentationDetents([.large])
    }

    private func send() {
        guard let reason else { return }
        sending = true
        failure = nil
        Task {
            defer { sending = false }
            do {
                try await Community.shared.report(pack, reason: reason, note: note)
                sent = true
            } catch {
                failure = (error as? APIError)?.message ?? "The report didn’t send. Check your connection and try again."
            }
        }
    }

    private func close() {
        dismiss()
    }
}

/// One reason to pick, with what it covers.
private struct ReasonRow: View {
    let reason: ReportReason
    let isSelected: Bool
    let select: () -> Void

    var body: some View {
        Button(action: select) {
            HStack(spacing: 12) {
                Image(systemName: isSelected ? "largecircle.fill.circle" : "circle")
                    .font(.system(size: 20))
                    .foregroundStyle(isSelected ? Theme.accent : Theme.muted)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(reason.title)
                        .font(Theme.text(16, weight: .bold))
                    Text(reason.detail)
                        .font(Theme.text(13, relativeTo: .footnote))
                        .foregroundStyle(Theme.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(12)
            .frame(minHeight: 44)
            .background(Theme.surface, in: .rect(cornerRadius: 12))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

extension ReportReason {
    var title: String {
        switch self {
        case .copyright: "Copyright"
        case .offensive: "Offensive"
        case .impersonation: "Pretending to be someone"
        case .childSafety: "A child’s safety"
        case .spam: "Spam"
        case .other: "Something else"
        }
    }

    var detail: String {
        switch self {
        case .copyright: "Someone else’s video, song, film or voice"
        case .offensive: "Hateful, threatening or sexual"
        case .impersonation: "Uses a real person’s name or voice without them"
        case .childSafety: "Puts a child at risk"
        case .spam: "Ads, scams or junk"
        case .other: "Say what it is in the note"
        }
    }
}
