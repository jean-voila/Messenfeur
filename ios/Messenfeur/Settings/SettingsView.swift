import MessenfeurCore
import MessageUI
import SwiftUI

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @State private var confirmReset = false
    @State private var accounts: [AccountRecord] = []
    @State private var telegramAvailable = false
    @State private var signIn: SignInService?
    @State private var signOut: AccountRecord?
    @State private var signOutFailed = false
    @State private var composingCarrier = false

    var body: some View {
        NavigationStack {
            Form {
                Section("Accounts") {
                    ForEach(services, id: \.self) { service in
                        let linked = accounts.filter { $0.service == service }
                        if linked.isEmpty {
                            Button { signIn = SignInService(service: service) } label: { accountLabel(service, title: nil, status: "Connect") }
                        } else {
                            ForEach(linked, id: \.id) { account in
                                Button {
                                    if account.status == .active { signOut = account }
                                    else { signIn = SignInService(service: service) }
                                } label: {
                                    accountLabel(service, title: account.displayName, status: account.status == .active ? "Connected" : "Sign in again")
                                }
                            }
                        }
                    }
                }
                if MFMessageComposeViewController.canSendText() {
                    Section {
                        Button("Write an SMS in Messages", systemImage: "message") { composingCarrier = true }
                    }
                }
                Section {
                    Label("Your messages are encrypted and stored on this device only.", systemImage: "lock.shield.fill")
                        .foregroundStyle(Color.primary.opacity(0.72))
                    Button("Delete local data", systemImage: "trash", role: .destructive) { confirmReset = true }
                } header: {
                    Text("Privacy")
                }
                Section("About") {
                    LabeledContent("Version") {
                        Text(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
                            .foregroundStyle(Color.primary.opacity(0.72))
                    }
                    Text("Free software under the GNU Affero General Public License v3.0")
                        .foregroundStyle(Color.primary.opacity(0.72))
                    Link(destination: URL(string: "https://github.com/jean-voila/Messenfeur")!) {
                        Label("Source code", systemImage: "chevron.left.forwardslash.chevron.right")
                    }
                }
            }
            .navigationTitle("Settings")
            .sheet(isPresented: $composingCarrier) { CarrierMessageComposer { composingCarrier = false } }
            .task(id: model.inboxRevision) { await reload() }
            .sheet(item: $signIn) { target in
                if let core = model.messenfeur?.core { AccountSignInView(core: core, service: target.service) }
            }
            .alert("Sign out of this account?", isPresented: Binding(get: { signOut != nil }, set: { if !$0 { signOut = nil } }), presenting: signOut) { account in
                Button("Cancel", role: .cancel) {}
                Button("Sign out", role: .destructive) { disconnect(account) }
            }
            .alert("Couldn’t sign out", isPresented: $signOutFailed) { Button("OK", role: .cancel) {} }
            .alert("Delete local data?", isPresented: $confirmReset) {
                Button("Cancel", role: .cancel) {}
                Button("Delete", role: .destructive) { model.resetLocalData() }
            } message: {
                Text("Deletes Messenfeur’s copy of your conversations and its key. Messages stay with each service.")
            }
        }
    }

    private var services: [ServiceKind] {
        [.signal, .instagram, .messenger, .whatsApp] + (telegramAvailable ? [.telegram] : [])
    }

    private func accountLabel(_ service: ServiceKind, title: String?, status: LocalizedStringResource) -> some View {
        HStack(spacing: 14) {
            ServiceBadge(service: service, size: 34)
            VStack(alignment: .leading) {
                Text(service.name).font(.headline)
                if let title, !title.isEmpty {
                    Text(title).font(.subheadline).foregroundStyle(Color.primary.opacity(0.72)).lineLimit(1)
                }
            }
            Spacer()
            Text(status).font(.subheadline).foregroundStyle(Color.primary.opacity(0.72))
        }
        .foregroundStyle(.primary)
    }

    private func reload() async {
        guard let core = model.messenfeur?.core else { return }
        if let result = try? await coreCall({ (try core.accounts(), core.telegramAvailable()) }) {
            accounts = result.0
            telegramAvailable = result.1
        }
    }

    private func disconnect(_ account: AccountRecord) {
        guard let core = model.messenfeur?.core else { return }
        Task {
            do { try await coreCall { try core.signOut(accountId: account.id) } }
            catch { signOutFailed = true }
        }
    }

    private struct SignInService: Identifiable {
        let service: ServiceKind
        var id: ServiceKind { service }
    }
}
