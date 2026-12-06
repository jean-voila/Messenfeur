import MessenfeurCore
import SwiftUI

struct RootView: View {
    @Environment(AppModel.self) private var model
    @State private var searchText = ""

    var body: some View {
        switch model.state {
        case .ready(let messenfeur):
            TabView {
                Tab("Chats", systemImage: "bubble.left.and.bubble.right.fill") {
                    NavigationStack {
                        InboxView(messenfeur: messenfeur, query: "")
                    }
                }
                Tab("Settings", systemImage: "gearshape.fill") {
                    SettingsView()
                }
                Tab(role: .search) {
                    NavigationStack {
                        InboxView(messenfeur: messenfeur, query: searchText, isSearch: true)
                    }
                    .searchable(text: $searchText, prompt: Text("Search conversations"))
                }
            }
            .tabBarMinimizeBehavior(.onScrollDown)
        case .unreadable:
            DatabaseErrorView()
        }
    }
}

private struct DatabaseErrorView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        ContentUnavailableView {
            Label("Your local data cannot be opened", systemImage: "lock.trianglebadge.exclamationmark")
        } description: {
            Text("The key that protects Messenfeur’s database is no longer available on this iPhone. Delete the local data to start again: messages stay with their services.")
        } actions: {
            Button("Delete local data", role: .destructive) { model.resetLocalData() }
                .buttonStyle(.glassProminent)
        }
    }
}
