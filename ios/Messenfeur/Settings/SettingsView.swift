import MessenfeurCore
import SwiftUI

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @State private var confirmReset = false

    var body: some View {
        NavigationStack {
            Form {
                Section("Accounts") {
                    AccountRow(service: .signal, status: "Coming soon")
                    AccountRow(service: .instagram, status: "Coming soon")
                }
                Section {
                    Label("Messages stored on this iPhone are encrypted, with a key kept in the Keychain of this device only. Nothing is backed up to iCloud and there is no Messenfeur server.", systemImage: "lock.shield.fill")
                        .foregroundStyle(.secondary)
                    Button("Delete local data", systemImage: "trash", role: .destructive) { confirmReset = true }
                } header: {
                    Text("Privacy")
                } footer: {
                    Text("Deletes Messenfeur’s copy of your conversations and its key. Messages stay with each service.")
                }
                Section("About") {
                    LabeledContent("Version", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
                    Text("Free software under the GNU Affero General Public License v3.0")
                        .foregroundStyle(.secondary)
                    Link(destination: URL(string: "https://github.com/jean-voila/Messenfeur")!) {
                        Label("Source code", systemImage: "chevron.left.forwardslash.chevron.right")
                    }
                }
            }
            .navigationTitle("Settings")
            .confirmationDialog("Delete local data?", isPresented: $confirmReset, titleVisibility: .visible) {
                Button("Delete", role: .destructive) { model.resetLocalData() }
            } message: {
                Text("Deletes Messenfeur’s copy of your conversations and its key. Messages stay with each service.")
            }
        }
    }
}

private struct AccountRow: View {
    let service: ServiceKind
    let status: LocalizedStringResource

    var body: some View {
        HStack(spacing: 14) {
            ServiceBadge(service: service, size: 34)
            VStack(alignment: .leading) {
                Text(service.name).font(.headline)
                Text(status).font(.subheadline).foregroundStyle(.secondary)
            }
        }
    }
}
