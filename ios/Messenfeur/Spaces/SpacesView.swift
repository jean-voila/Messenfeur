import MessenfeurCore
import SwiftUI

/// Symbols and colors offered for spaces, shared with Android (`icon:<name>` or an emoji).
enum SpaceStyle {
    static let colors: [(value: UInt32, name: LocalizedStringResource)] = [
        (0xFF2F80ED, "Blue"), (0xFF10A090, "Teal"), (0xFF2C9154, "Green"),
        (0xFFA3DA1F, "Lime"), (0xFFF2B01E, "Amber"), (0xFFE85C24, "Orange"),
        (0xFFDF4F88, "Pink"), (0xFF7A69EE, "Purple"), (0xFF8E8E9A, "Gray"),
        (0xFFB82318, "Red"),
    ]
    static let icons: [(key: String, symbol: String)] = [
        ("work", "briefcase.fill"), ("home", "house.fill"), ("family", "person.3.fill"),
        ("school", "graduationcap.fill"), ("favorite", "heart.fill"), ("games", "gamecontroller.fill"),
        ("travel", "airplane"), ("music", "music.note"), ("star", "star.fill"), ("chat", "bubble.left.and.bubble.right.fill"),
    ]
    static let emoji = ["💼", "🏠", "👨‍👩‍👧", "❤️", "🎓", "🎮", "⚽", "✈️", "🎵", "🛒", "🍽️", "🌿"]

    static func sfSymbol(_ symbol: String) -> String? {
        icons.first { "icon:\($0.key)" == symbol }?.symbol
    }
}

/// The symbol of a space in a tinted circle.
struct SpaceSymbol: View {
    let symbol: String
    let color: UInt32
    var size: CGFloat = 28
    var filled = false

    private var symbolColor: Color {
        guard filled else { return .primary }

        func linearComponent(_ shift: Int) -> Double {
            let component = Double((color >> shift) & 0xFF) / 255
            return component <= 0.04045 ? component / 12.92 : pow((component + 0.055) / 1.055, 2.4)
        }

        let luminance = 0.2126 * linearComponent(16) + 0.7152 * linearComponent(8) + 0.0722 * linearComponent(0)
        return luminance > 0.179 ? .black : .white
    }

    var body: some View {
        ZStack {
            Circle().fill(filled ? color.color : color.color.opacity(0.22))
            if let sf = SpaceStyle.sfSymbol(symbol) {
                Image(systemName: sf).font(.system(size: size * 0.45, weight: .semibold)).foregroundStyle(symbolColor)
            } else {
                Text(symbol).font(.system(size: size * 0.5))
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// The person's spaces: create, edit, order and delete them.
struct SpacesView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let messenfeur: Messenfeur

    @State private var spaces: [SpaceRecord] = []
    @State private var editing: SpaceRecord?
    @State private var creating = false

    var body: some View {
        NavigationStack {
            List {
                ForEach(spaces, id: \.id) { space in
                    Button { editing = space } label: {
                        HStack(spacing: 14) {
                            SpaceSymbol(symbol: space.symbol, color: space.color, size: 34)
                            Text(space.name).foregroundStyle(.primary)
                            Spacer()
                            if space.unread > 0 { Text("\(space.unread)").foregroundStyle(.secondary) }
                        }
                    }
                }
                .onMove(perform: move)
                .onDelete(perform: delete)
            }
            .overlay {
                if spaces.isEmpty { ContentUnavailableView("No spaces", systemImage: "square.stack.3d.up") }
            }
            .navigationTitle("Spaces")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { EditButton() }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("New space", systemImage: "plus") { creating = true }
                }
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
            .sheet(isPresented: $creating) { SpaceEditor(messenfeur: messenfeur, space: nil) }
            .sheet(item: $editing) { space in SpaceEditor(messenfeur: messenfeur, space: space) }
            .task(id: model.inboxRevision) { await reload() }
        }
    }

    private func reload() async {
        let core = messenfeur.core
        spaces = (try? await coreCall { try core.spaces() }) ?? []
    }

    private func move(from source: IndexSet, to destination: Int) {
        spaces.move(fromOffsets: source, toOffset: destination)
        let ids = spaces.map(\.id)
        let core = messenfeur.core
        Task { _ = try? await coreCall { try core.orderSpaces(ids: ids) } }
    }

    private func delete(at offsets: IndexSet) {
        let ids = offsets.map { spaces[$0].id }
        let core = messenfeur.core
        Task { for id in ids { _ = try? await coreCall { try core.deleteSpace(id: id) } } }
    }
}

extension SpaceRecord: @retroactive Identifiable {}

/// A conversation a sheet is about.
struct SheetConversation: Identifiable {
    let reference: ConversationRef
    var id: String { reference.accountId + "/" + reference.remoteId }
}

/// Creates a space, or edits one.
struct SpaceEditor: View {
    @Environment(\.dismiss) private var dismiss
    let messenfeur: Messenfeur
    let space: SpaceRecord?
    var onSaved: (SpaceRecord) -> Void = { _ in }

    @State private var name = ""
    @State private var symbol = SpaceStyle.emoji[0]
    @State private var color = SpaceStyle.colors[0].value
    @State private var other = ""

    private let choices = [GridItem(.adaptive(minimum: 44), spacing: 6)]

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack(spacing: 14) {
                        SpaceSymbol(symbol: symbol, color: color, size: 44, filled: true)
                        TextField("Name", text: $name)
                    }
                }
                Section("Emoji or icon") {
                    LazyVGrid(columns: choices, spacing: 6) {
                        ForEach(SpaceStyle.emoji, id: \.self) { emoji in
                            choice(selected: symbol == emoji) { symbol = emoji } content: { Text(emoji).font(.title3) }
                        }
                        ForEach(SpaceStyle.icons, id: \.key) { icon in
                            choice(selected: symbol == "icon:\(icon.key)") { symbol = "icon:\(icon.key)" } content: {
                                Image(systemName: icon.symbol)
                            }
                        }
                    }
                    TextField("Other emoji", text: $other)
                        .onChange(of: other) { _, typed in if let first = typed.first { symbol = String(first) } }
                }
                Section("Color") {
                    LazyVGrid(columns: choices, spacing: 6) {
                        ForEach(SpaceStyle.colors, id: \.value) { swatch in
                            Button { color = swatch.value } label: {
                                Circle().fill(swatch.value.color)
                                    .overlay {
                                        if swatch.value == color {
                                            Image(systemName: "checkmark.circle.fill")
                                                .symbolRenderingMode(.palette)
                                                .foregroundStyle(.white, .black)
                                        }
                                    }
                                    .frame(width: 26, height: 26)
                                    .frame(width: 44, height: 44)
                                    .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(Text(swatch.name))
                            .accessibilityAddTraits(swatch.value == color ? .isSelected : [])
                        }
                    }
                }
            }
            .navigationTitle(space == nil ? "New space" : "Edit space")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", action: save).disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .onAppear {
                if let space {
                    name = space.name
                    symbol = space.symbol
                    color = space.color
                }
            }
        }
        .presentationDetents([.large])
    }

    private func choice(selected: Bool, action: @escaping () -> Void, @ViewBuilder content: () -> some View) -> some View {
        Button(action: action) {
            content()
                .frame(width: 44, height: 44)
                .background(selected ? AnyShapeStyle(.tint.opacity(0.25)) : AnyShapeStyle(.fill.tertiary), in: .rect(cornerRadius: selected ? 12 : 20))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .animation(.spring(duration: 0.25), value: selected)
    }

    private func save() {
        let core = messenfeur.core
        let id = space?.id
        let name = name
        let symbol = symbol
        let color = color
        Task {
            if let saved = try? await coreCall({ try core.saveSpace(id: id, name: name, symbol: symbol, color: color) }) {
                onSaved(saved)
                dismiss()
            }
        }
    }
}
