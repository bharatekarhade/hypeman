import HypemanKit
import OSLog
import SwiftData
import SwiftUI

/// Who yells (MV-01 to MV-06): the user's library of voices, the default one goals use, shuffle, and recording their own.
struct VoicesSection: View {
    @State private var voices = Voices.shared
    @State private var showRecorder = false
    @State private var confirmRemove: Motivator?
    @State private var failure: String?

    private let log = Logger(subsystem: "com.hypeman.app", category: "VoicesSection")

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            ForEach(voices.all) { voice in
                VoiceRow(voice: voice, isSelected: voice.id == voices.defaultID) {
                    voices.use(voice.id)
                } remove: {
                    confirmRemove = voice
                }
            }
            Toggle(isOn: Binding(get: { voices.shuffle }, set: voices.setShuffle)) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Shuffle")
                        .font(Theme.text(17, weight: .bold))
                    Text("A random voice from your library on every yell.")
                        .font(Theme.text(13, relativeTo: .footnote))
                        .foregroundStyle(Theme.muted)
                }
            }
            .tint(Theme.accent)
            .padding(16)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18))
            Button { showRecorder = true } label: {
                Label("RECORD YOUR OWN", systemImage: "mic.fill")
                    .font(Theme.display(20, relativeTo: .headline))
                    .kerning(1.2)
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(Theme.ink, lineWidth: 1.5))
            }
            .buttonStyle(.plain)
        }
        .sheet(isPresented: $showRecorder, onDismiss: voices.refresh) { RecordVoiceSheet() }
        .confirmationDialog("Remove \(confirmRemove?.title ?? "this voice")?",
                            isPresented: Binding(get: { confirmRemove != nil }, set: { if !$0 { confirmRemove = nil } }),
                            titleVisibility: .visible, presenting: confirmRemove) { voice in
            Button("Remove", role: .destructive) { remove(voice) }
        } message: { voice in
            Text(voice.kind == .pack ? "You can download it again from the store." : "This can’t be undone.")
        }
        .alert("Something went wrong", isPresented: Binding(get: { failure != nil }, set: { if !$0 { failure = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(failure ?? "")
        }
    }

    private func remove(_ voice: Motivator) {
        do {
            try voices.remove(voice.id)
        } catch {
            log.error("Could not remove \(voice.id): \(error)")
            failure = "Please try again."
        }
    }
}

/// Your voices and the store on one screen.
struct VoicesView: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                header
                    .padding(.bottom, 8)
                SectionLabel("YOUR VOICES")
                VoicesSection()
                SectionLabel("STORE")
                    .padding(.top, 16)
                PackStore()
            }
            .padding(EdgeInsets(top: 24, leading: 20, bottom: 24, trailing: 20))
        }
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
    }

    private var header: some View {
        HStack(alignment: .firstTextBaseline) {
            VStack(alignment: .leading, spacing: 4) {
                Text("VOICES")
                    .font(Theme.display(46))
                    .accessibilityAddTraits(.isHeader)
                Text("Pick who yells at you.")
                    .font(Theme.text(14, relativeTo: .subheadline))
                    .foregroundStyle(Theme.muted)
            }
            Spacer()
            Button("Done") { dismiss() }
                .font(Theme.text(16, weight: .bold))
                .foregroundStyle(Theme.ink)
                .frame(minWidth: 44, minHeight: 44)
        }
    }
}

/// One voice in the library: a preview button, what it is, and whether it's the one in use.
struct VoiceRow: View {
    let voice: Motivator
    let isSelected: Bool
    let select: () -> Void
    var remove: (() -> Void)?

    var body: some View {
        HStack(spacing: 12) {
            Button(action: preview) {
                Image(systemName: "play.fill")
                    .font(.system(size: 14, weight: .bold))
                    .frame(width: 40, height: 40)
                    .background(Theme.background, in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Play \(voice.title)")
            Button(action: select) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(voice.title)
                            .font(Theme.text(17, weight: .bold))
                            .lineLimit(2)
                        Text(detail)
                            .font(Theme.text(13, relativeTo: .footnote))
                            .foregroundStyle(Theme.muted)
                    }
                    Spacer(minLength: 8)
                    if isSelected {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 22))
                            .foregroundStyle(Theme.accent)
                    }
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(isSelected ? .isSelected : [])
            if let remove, voice.kind != .builtIn {
                Menu {
                    Button("Remove", systemImage: "trash", role: .destructive, action: remove)
                } label: {
                    Image(systemName: "ellipsis")
                        .frame(width: 32, height: 44)
                }
                .accessibilityLabel("Options for \(voice.title)")
            }
        }
        .padding(EdgeInsets(top: 8, leading: 12, bottom: 8, trailing: 12))
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18))
        .overlay {
            if isSelected {
                RoundedRectangle(cornerRadius: 18).stroke(Theme.accent, lineWidth: 2)
            }
        }
    }

    private var detail: String {
        switch voice.kind {
        case .builtIn: "Hypeman’s own voice. Always on your phone."
        case .pack: "Pack · all four moments"
        case .recording: "Your recording · " + voice.clips.map(\.role.title).joined(separator: ", ")
        }
    }

    /// The START clip, or whatever it has.
    private func preview() {
        guard let clip = voice.clip(for: .start) ?? voice.clips.first,
              let url = MotivatorLibrary.shared.url(of: clip, in: voice) else { return }
        ClipPreview.shared.play(url)
    }
}

/// The voice for one goal (GL-08). Picking the default makes the goal follow it.
struct VoicePickerSheet: View {
    let goal: Goal
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var context
    @State private var voices = MotivatorLibrary.shared.all
    @State private var failure = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("VOICE")
                        .font(Theme.display(36))
                        .accessibilityAddTraits(.isHeader)
                    Text("Who yells for “\(goal.title)”.")
                        .font(Theme.text(15, relativeTo: .subheadline))
                        .foregroundStyle(Theme.muted)
                }
                .padding(.bottom, 8)
                Button { choose(nil) } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("My default voice")
                                .font(Theme.text(17, weight: .bold))
                            Text(defaultTitle)
                                .font(Theme.text(13, relativeTo: .footnote))
                                .foregroundStyle(Theme.muted)
                        }
                        Spacer()
                        if goal.motivatorID == nil {
                            Image(systemName: "checkmark.circle.fill")
                                .font(.system(size: 22))
                                .foregroundStyle(Theme.accent)
                        }
                    }
                    .padding(16)
                    .frame(minHeight: 44)
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18))
                }
                .buttonStyle(.plain)
                ForEach(voices) { voice in
                    VoiceRow(voice: voice, isSelected: goal.motivatorID == voice.id) { choose(voice.id) }
                }
            }
            .padding(EdgeInsets(top: 28, leading: 20, bottom: 24, trailing: 20))
        }
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
        .presentationDetents([.medium, .large])
        .alert("Couldn’t save the voice", isPresented: $failure) {
            Button("OK", role: .cancel) {}
        }
    }

    private var defaultTitle: String {
        let library = MotivatorLibrary.shared
        return library.motivator(library.defaultID)?.title ?? "Default pack"
    }

    private func choose(_ id: String?) {
        do {
            try GoalStore.setMotivator(goal.id, to: id, in: context)
            dismiss()
        } catch {
            failure = true
        }
    }
}
