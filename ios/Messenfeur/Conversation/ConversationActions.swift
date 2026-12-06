import MessenfeurCore
import SwiftUI

struct ConversationPeopleView: View {
    let conversation: ConversationSummaryRecord
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section {
                    VStack(spacing: 10) {
                        ConversationAvatar(name: conversation.shownTitle, service: nil, isGroup: conversation.kind == .group, size: 78)
                        Text(conversation.shownTitle).font(.title2.bold())
                    }
                    .frame(maxWidth: .infinity)
                    .listRowBackground(Color.clear)
                }
                if conversation.kind == .group, !conversation.participants.isEmpty {
                    Section("Members") {
                        ForEach(conversation.participants, id: \.remoteId) { person in
                            HStack(spacing: 12) {
                                ConversationAvatar(name: person.label, service: nil, isGroup: false, size: 34)
                                Text(person.label)
                            }
                        }
                    }
                }
            }
            .navigationTitle("Conversation details")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }
}

struct ConversationPollView: View {
    let core: MessenfeurCore
    let reference: ConversationRef
    @Environment(\.dismiss) private var dismiss
    @State private var question = ""
    @State private var options = ["", ""]
    @State private var multiple = false
    @State private var sending = false
    @State private var failed = false

    private var cleanOptions: [String] {
        options.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField("Question", text: $question)
                Section("Options") {
                    ForEach(options.indices, id: \.self) { index in
                        TextField("Option \(index + 1)", text: $options[index])
                    }
                    if options.count < 10 {
                        Button("Add option", systemImage: "plus") { options.append("") }
                    }
                }
                Toggle("Allow multiple answers", isOn: $multiple)
            }
            .disabled(sending)
            .navigationTitle("New poll")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() }.disabled(sending) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Send", action: send)
                        .disabled(sending || question.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || cleanOptions.count < 2)
                }
            }
            .alert("Couldn’t send the poll", isPresented: $failed) { Button("OK", role: .cancel) {} }
        }
        .interactiveDismissDisabled(sending)
    }

    private func send() {
        sending = true
        let question = question.trimmingCharacters(in: .whitespacesAndNewlines)
        let options = cleanOptions
        let multiple = multiple
        Task {
            defer { sending = false }
            do {
                _ = try await coreCall { try core.sendPoll(reference: reference, question: question, options: options, multiple: multiple) }
                dismiss()
            } catch { failed = true }
        }
    }
}

struct ConversationStickersView: View {
    let core: MessenfeurCore
    let reference: ConversationRef
    @Environment(\.dismiss) private var dismiss
    @State private var packs: [StickerPackRecord]?
    @State private var working = false
    @State private var failed = false

    var body: some View {
        NavigationStack {
            Group {
                if let packs {
                    if packs.isEmpty {
                        ContentUnavailableView("No stickers", systemImage: "face.smiling")
                    } else {
                        List {
                            ForEach(packs, id: \.id) { pack in
                                Section(pack.title) {
                                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 72))]) {
                                        ForEach(pack.stickers, id: \.id) { sticker in
                                            Button { send(sticker) } label: {
                                                AsyncImage(url: URL(string: sticker.url)) { image in
                                                    image.resizable().scaledToFit()
                                                } placeholder: { Image(systemName: "face.smiling") }
                                                .frame(width: 56, height: 56)
                                                .padding(6)
                                            }
                                            .buttonStyle(.plain)
                                            .accessibilityLabel(Text(sticker.description))
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    ProgressView()
                }
            }
            .disabled(working)
            .navigationTitle("Stickers")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() }.disabled(working) } }
            .task {
                do { packs = try await coreCall { try core.stickerTray(reference: reference) } }
                catch { packs = []; failed = true }
            }
            .alert("Couldn’t load or send stickers", isPresented: $failed) { Button("OK", role: .cancel) {} }
        }
        .interactiveDismissDisabled(working)
    }

    private func send(_ sticker: StickerRecord) {
        working = true
        Task {
            defer { working = false }
            do {
                _ = try await coreCall { try core.sendSticker(reference: reference, sticker: sticker, replyTo: nil) }
                dismiss()
            } catch { failed = true }
        }
    }
}
