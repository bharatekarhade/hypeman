import AVKit
import HypemanKit
import OSLog
import SwiftUI

/// Making a community pack, or looking after one: its details, its four clips, and Submit for review. A pack changes
/// only while it's a draft or after a rejection; in review, live or taken down, this shows where it stands.
struct PackEditorSheet: View {
    /// Nil for a new pack: the details come first, and the pack exists once they're saved.
    let packID: UUID?

    @State private var account = Account.shared
    @State private var pack: MyPack?
    @State private var title = ""
    @State private var description = ""
    @State private var isExplicit = false
    @State private var editingDetails = false
    @State private var name = ""
    @State private var termsAccepted = false
    @State private var adding: ClipRole?
    @State private var watching: MyClip?
    @State private var editingLine: MyClip?
    @State private var line = ""
    @State private var confirmDelete = false
    @State private var busy = false
    @State private var failure: String?
    @Environment(\.dismiss) private var dismiss
    @FocusState private var typing: Bool

    private let log = Logger(subsystem: "dev.tinyme.hypeman", category: "PackEditorSheet")

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack(alignment: .top) {
                    Text((pack?.title ?? "New pack").uppercased())
                        .font(Theme.display(36))
                        .lineLimit(2)
                        .accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 12)
                    CloseButton()
                }
                if let pack {
                    statusNote(pack)
                    if editingDetails {
                        detailsForm(saveLabel: "SAVE")
                    } else {
                        details(pack)
                    }
                    clips(pack)
                    if pack.isChangeable {
                        submitSection(pack)
                    }
                    if pack.status != .removed {
                        Button(pack.status == .published ? "Take it out of the store" : "Delete pack", role: .destructive) {
                            confirmDelete = true
                        }
                        .font(Theme.text(15, weight: .bold, relativeTo: .subheadline))
                        .frame(maxWidth: .infinity, minHeight: 44)
                    }
                } else if packID == nil {
                    Text("Four short clips that yell at people to get their goals done. Film yourself, or anyone who said yes.")
                        .font(Theme.text(15, relativeTo: .subheadline))
                        .foregroundStyle(Theme.muted)
                    detailsForm(saveLabel: "NEXT: ADD CLIPS")
                } else if failure == nil {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 120)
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
        .disabled(busy)
        .task { await load() }
        // Clips process on the server for a little while after they upload: keep checking until they're done.
        .task(id: pack?.isProcessing) {
            while pack?.isProcessing == true, !Task.isCancelled {
                try? await Task.sleep(for: .seconds(3))
                await reload()
            }
        }
        .sheet(item: $adding) { role in
            if let pack {
                ClipUploadSheet(packID: pack.id, role: role, caption: pack.clip(role)?.caption ?? "") {
                    Task { await reload() }
                }
            }
        }
        .sheet(item: $watching) { clip in
            ClipWatchSheet(clip: clip)
        }
        .alert("The line", isPresented: Binding(get: { editingLine != nil }, set: { if !$0 { editingLine = nil } })) {
            TextField("What the clip says", text: $line)
            Button("Save") { saveLine() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Shown under the clip, word for word.")
        }
        .confirmationDialog(pack?.status == .published ? "Take “\(pack?.title ?? "")” out of the store?" : "Delete “\(pack?.title ?? "")”?",
                            isPresented: $confirmDelete, titleVisibility: .visible) {
            Button(pack?.status == .published ? "Take it out" : "Delete", role: .destructive) { delete() }
        } message: {
            Text(pack?.status == .published ? "People who already have it keep it." : "Its clips go too. This can’t be undone.")
        }
    }

    // MARK: Pieces

    @ViewBuilder
    private func statusNote(_ pack: MyPack) -> some View {
        let note: (String, Bool)? = switch pack.status {
        case .draft: nil
        case .inReview: ("Waiting for review. You’ll see it here when it’s decided, usually within a couple of days.", false)
        case .published: ("Live in the Community shelf as “by \(pack.ownerName ?? "you")”.", false)
        case .rejected: ("Needs changes: \(pack.rejectionReason ?? "it didn’t pass review.") Fix it and submit again.", true)
        case .removed: pack.takenDown
            ? ("Taken down for breaking the community rules: \(pack.takedownReason ?? "").", true)
            : ("Out of the store. People who have it keep it.", false)
        }
        if let (text, warning) = note {
            HStack(alignment: .top, spacing: 10) {
                PackStatusChip(pack: pack)
                Text(text)
                    .font(Theme.text(14, relativeTo: .footnote))
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(14)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(warning ? Color.red.opacity(0.6) : Theme.line))
        }
    }

    private func details(_ pack: MyPack) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(pack.description)
                .font(Theme.text(16, relativeTo: .body))
            if pack.isExplicit {
                Text("EXPLICIT LANGUAGE")
                    .font(Theme.text(11, weight: .bold, relativeTo: .caption2))
                    .kerning(1.2)
                    .foregroundStyle(Theme.muted)
            }
            if pack.isChangeable {
                Button("Edit name and description") {
                    title = pack.title
                    description = pack.description
                    isExplicit = pack.isExplicit
                    editingDetails = true
                }
                .font(Theme.text(15, weight: .bold, relativeTo: .subheadline))
                .foregroundStyle(Theme.ink)
                .underline()
                .frame(minHeight: 44)
            }
        }
    }

    private func detailsForm(saveLabel: String) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionLabel("NAME")
            TextField("Gym Yells", text: $title)
                .focused($typing)
                .font(Theme.text(17, weight: .semibold))
                .padding(14)
                .background(Theme.surface, in: RoundedRectangle(cornerRadius: 12))
                .onChange(of: title) { _, new in if new.count > 60 { title = String(new.prefix(60)) } }
            SectionLabel("DESCRIPTION")
            TextField("Who’s yelling, and what they’re like", text: $description, axis: .vertical)
                .focused($typing)
                .lineLimit(2...5)
                .font(Theme.text(16))
                .padding(14)
                .background(Theme.surface, in: RoundedRectangle(cornerRadius: 12))
                .onChange(of: description) { _, new in if new.count > 500 { description = String(new.prefix(500)) } }
            Toggle(isOn: $isExplicit) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Explicit language")
                        .font(Theme.text(16, weight: .bold))
                    Text("Swearing. People who turned it off won’t see it.")
                        .font(Theme.text(13, relativeTo: .footnote))
                        .foregroundStyle(Theme.muted)
                }
            }
            .tint(Theme.accent)
            .padding(14)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 12))
            HStack(spacing: 10) {
                primaryButton(saveLabel, enabled: canSaveDetails, action: saveDetails)
                if pack != nil {
                    Button("Cancel") { editingDetails = false }
                        .font(Theme.text(16, weight: .bold))
                        .foregroundStyle(Theme.ink)
                        .frame(minWidth: 80, minHeight: 52)
                }
            }
        }
    }

    private func clips(_ pack: MyPack) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionLabel("CLIPS")
            if pack.isChangeable {
                Text("Up to 15 seconds each, with the line it says. Only you, or people who said yes; no music, films or anyone famous.")
                    .font(Theme.text(14, relativeTo: .footnote))
                    .foregroundStyle(Theme.muted)
            }
            ForEach(ClipRole.allCases, id: \.self) { role in
                ClipSlot(role: role, clip: pack.clip(role), changeable: pack.isChangeable,
                         add: { adding = role },
                         watch: { watching = $0 },
                         editLine: { clip in
                             line = clip.caption ?? ""
                             editingLine = clip
                         })
            }
        }
    }

    private func submitSection(_ pack: MyPack) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionLabel("SUBMIT FOR REVIEW")
            VStack(alignment: .leading, spacing: 6) {
                Text("Shown as “by …”")
                    .font(Theme.text(13, weight: .bold, relativeTo: .footnote))
                    .foregroundStyle(Theme.muted)
                TextField("Your name", text: $name)
                    .focused($typing)
                    .textContentType(.nickname)
                    .font(Theme.text(17, weight: .semibold))
                    .padding(14)
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 12))
                    .onChange(of: name) { _, new in if new.count > 40 { name = String(new.prefix(40)) } }
            }
            Button { termsAccepted.toggle() } label: {
                HStack(alignment: .top, spacing: 12) {
                    Image(systemName: termsAccepted ? "checkmark.square.fill" : "square")
                        .font(.system(size: 22))
                        .foregroundStyle(termsAccepted ? Theme.accent : Theme.muted)
                    Text("These clips are me, or people who said yes. They use no one else’s music, film or voice, and they follow the community rules.")
                        .font(Theme.text(14, relativeTo: .footnote))
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(termsAccepted ? .isSelected : [])
            Link("Read the community rules", destination: Legal.community)
                .font(Theme.text(14, weight: .bold, relativeTo: .footnote))
                .foregroundStyle(Theme.ink)
                .underline()
            primaryButton(busy ? "SUBMITTING…" : "SUBMIT", enabled: pack.isComplete && termsAccepted && !trimmedName.isEmpty) {
                submit(pack)
            }
            if !pack.isComplete {
                Text("Add all four clips to submit.")
                    .font(Theme.text(13, relativeTo: .footnote))
                    .foregroundStyle(Theme.muted)
            }
        }
        .padding(.top, 6)
    }

    private func primaryButton(_ label: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(Theme.display(22, relativeTo: .headline))
                .kerning(1.3)
                .frame(maxWidth: .infinity, minHeight: 52)
                .background(Theme.accent, in: RoundedRectangle(cornerRadius: 14))
                .foregroundStyle(Theme.onAccent)
        }
        .buttonStyle(.pressable)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.5)
    }

    // MARK: Actions

    private var canSaveDetails: Bool {
        !title.trimmingCharacters(in: .whitespaces).isEmpty && !description.trimmingCharacters(in: .whitespaces).isEmpty
    }

    private var trimmedName: String {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func load() async {
        name = account.session?.user.displayName ?? ""
        guard let packID else { return }
        do {
            pack = try await PackMaker.shared.pack(packID)
        } catch {
            log.error("Could not load pack \(packID): \(error)")
            failure = message(for: error, otherwise: "Couldn’t load the pack. Check your connection.")
        }
    }

    private func reload() async {
        guard let id = pack?.id else { return }
        do {
            pack = try await PackMaker.shared.pack(id)
        } catch {
            log.error("Could not reload pack \(id): \(error)")
        }
    }

    private func run(_ fallback: String, _ work: @escaping () async throws -> Void) {
        busy = true
        failure = nil
        typing = false
        Task {
            defer { busy = false }
            do {
                try await work()
            } catch {
                log.error("\(fallback): \(error)")
                failure = message(for: error, otherwise: fallback)
            }
        }
    }

    private func saveDetails() {
        run("Couldn’t save. Please try again.") {
            if let id = pack?.id {
                pack = try await PackMaker.shared.edit(id, title: title, description: description, isExplicit: isExplicit)
            } else {
                pack = try await PackMaker.shared.create(title: title, description: description, isExplicit: isExplicit)
            }
            editingDetails = false
        }
    }

    private func saveLine() {
        guard let clip = editingLine else { return }
        let caption = line
        run("Couldn’t save the line. Please try again.") {
            try await PackMaker.shared.editLine(clip.id, caption: caption)
            await reload()
        }
    }

    private func submit(_ pack: MyPack) {
        let name = trimmedName
        run("Couldn’t submit. Please try again.") {
            if name != account.session?.user.displayName {
                try await account.rename(name)
            }
            self.pack = try await PackMaker.shared.submit(pack.id, termsAccepted: termsAccepted)
        }
    }

    private func delete() {
        guard let id = pack?.id else { return }
        run("Couldn’t delete it. Please try again.") {
            try await PackMaker.shared.delete(id)
            dismiss()
        }
    }

    private func message(for error: Error, otherwise fallback: String) -> String {
        (error as? APIError).flatMap { $0.code.hasPrefix("HTTP_") ? nil : $0.message } ?? fallback
    }
}

extension ClipRole: @retroactive Identifiable {
    public var id: String { rawValue }
}

/// One of the four clips in the editor: empty, uploading, processing, ready to watch, or failed with why.
private struct ClipSlot: View {
    let role: ClipRole
    let clip: MyClip?
    let changeable: Bool
    let add: () -> Void
    let watch: (MyClip) -> Void
    let editLine: (MyClip) -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            thumb
            VStack(alignment: .leading, spacing: 4) {
                Text(role.title.uppercased())
                    .font(Theme.display(20, relativeTo: .headline))
                Text(role.whenItPlays)
                    .font(Theme.text(12, relativeTo: .caption))
                    .foregroundStyle(Theme.muted)
                if let caption = clip?.caption {
                    Text("“\(caption)”")
                        .font(Theme.text(15, weight: .semibold, relativeTo: .subheadline))
                        .lineLimit(3)
                }
                status
                if changeable {
                    HStack(spacing: 14) {
                        Button(clip == nil ? "Add clip" : "Replace", action: add)
                        if let clip, clip.status == .ready {
                            Button("Edit line") { editLine(clip) }
                        }
                    }
                    .font(Theme.text(15, weight: .bold, relativeTo: .subheadline))
                    .foregroundStyle(Theme.ink)
                    .underline()
                    .frame(minHeight: 36)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(12)
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16))
    }

    @ViewBuilder
    private var thumb: some View {
        let shape = RoundedRectangle(cornerRadius: 10)
        if let clip, clip.status == .ready, let url = clip.thumbUrl {
            Button { watch(clip) } label: {
                AsyncImage(url: url) { image in
                    image.resizable().scaledToFill()
                } placeholder: {
                    Theme.thumb
                }
                .frame(width: 72, height: 128)
                .clipShape(shape)
                .overlay {
                    Image(systemName: "play.fill")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 36, height: 36)
                        .background(.black.opacity(0.55), in: Circle())
                }
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Watch the \(role.title) clip")
        } else {
            shape.fill(Theme.thumb)
                .frame(width: 72, height: 128)
                .overlay {
                    if clip?.status == .uploading || clip?.status == .processing {
                        ProgressView()
                    } else {
                        Image(systemName: clip?.status == .failed ? "exclamationmark.triangle" : "video.badge.plus")
                            .foregroundStyle(Theme.muted)
                    }
                }
                .onTapGesture { if changeable { add() } }
        }
    }

    @ViewBuilder
    private var status: some View {
        switch clip?.status {
        case .uploading?: label("Uploading…")
        case .processing?: label("Getting it ready…")
        case .failed?: label(clip?.failureReason ?? "That one didn’t work. Try another file.", color: .red)
        case .ready?: label(clip?.durationMs.map { String(format: "%.1f s", Double($0) / 1000) } ?? "Ready")
        case nil: label("Not added yet")
        }
    }

    private func label(_ text: String, color: Color = Theme.muted) -> some View {
        Text(text)
            .font(Theme.text(13, relativeTo: .footnote))
            .foregroundStyle(color)
    }
}

/// A ready clip, played as people will see it.
private struct ClipWatchSheet: View {
    let clip: MyClip
    @State private var player = AVPlayer()

    var body: some View {
        VStack(spacing: 16) {
            HStack {
                Text(clip.role.title.uppercased())
                    .font(Theme.display(30))
                Spacer()
                CloseButton()
            }
            VideoPlayer(player: player)
                .aspectRatio(9 / 16, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: 14))
            if let caption = clip.caption {
                Text("“\(caption)”")
                    .font(Theme.text(17, weight: .bold))
                    .multilineTextAlignment(.center)
            }
        }
        .padding(20)
        .frame(maxHeight: .infinity, alignment: .top)
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
        .onAppear {
            guard let url = clip.videoUrl else { return }
            try? AVAudioSession.sharedInstance().setCategory(.playback)
            player.replaceCurrentItem(with: AVPlayerItem(url: url))
            player.play()
        }
        .onDisappear { player.pause() }
    }
}
