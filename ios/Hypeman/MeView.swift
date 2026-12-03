import HypemanKit
import SwiftUI

/// The Me tab: the account and its goal backup, your voices, the packs you made, the apps that lock, and the legal links.
struct MeView: View {
    @State private var showLock = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text("ME")
                    .font(Theme.display(46))
                    .accessibilityAddTraits(.isHeader)
                    .padding(.bottom, 8)
                SectionLabel("ACCOUNT")
                AccountSection()
                SectionLabel("YOUR VOICES")
                    .padding(.top, 16)
                VoicesSection()
                SectionLabel("YOUR PACKS")
                    .padding(.top, 16)
                MyPacksSection()
                SectionLabel("HARD MODE")
                    .padding(.top, 16)
                lockRow
                LegalLinks()
                    .padding(.top, 8)
            }
            .padding(EdgeInsets(top: 8, leading: 20, bottom: 24, trailing: 20))
        }
        .background(Theme.background)
        .foregroundStyle(Theme.ink)
        .tabSheet(isPresented: $showLock) { LockSheet() }
    }

    private var lockRow: some View {
        Button { showLock = true } label: {
            HStack(spacing: 12) {
                Image(systemName: "lock.fill")
                    .font(.system(size: 14, weight: .bold))
                    .frame(width: 40, height: 40)
                    .background(Theme.background, in: Circle())
                VStack(alignment: .leading, spacing: 2) {
                    Text("Lock my apps")
                        .font(Theme.text(17, weight: .bold))
                    Text("Apps that stay locked while a goal is overdue.")
                        .font(Theme.text(13, relativeTo: .footnote))
                        .foregroundStyle(Theme.muted)
                }
                Spacer(minLength: 8)
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(Theme.muted)
            }
            .padding(EdgeInsets(top: 8, leading: 12, bottom: 8, trailing: 12))
            .frame(minHeight: 44)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
