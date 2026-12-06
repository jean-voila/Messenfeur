import MessenfeurCore
import PhotosUI
import SwiftUI

/// How a conversation looks. Instagram conversations have a rail of shared themes, which the
/// other people see too; every other choice stays on this device.
struct AppearanceView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.colorScheme) private var scheme
    let messenfeur: Messenfeur
    let reference: ConversationRef

    @State private var catalog: AppearanceCatalogRecord?
    @State private var appearance: ConversationAppearanceRecord?
    @State private var loadingInstagram = false
    @State private var sharing: String?
    @State private var sharingNow: String?
    @State private var failed = false
    @State private var photo: PhotosPickerItem?

    var body: some View {
        Group {
            if let catalog, let appearance {
                content(catalog, appearance)
            } else {
                ProgressView()
            }
        }
        .navigationTitle("Appearance")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let appearance, appearance.theme != nil || appearance.palette != nil || appearance.wallpaper != nil {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Reset") { choose(nil, nil, nil) }
                }
            }
        }
        .task(id: model.appearanceRevision) { await reload() }
        .task { await refreshInstagram() }
        .onChange(of: photo) { _, item in Task { await usePhoto(item) } }
        .alert("Change the theme for everyone?", isPresented: Binding(get: { sharing != nil }, set: { if !$0 { sharing = nil } })) {
            Button("Change") { if let theme = sharing { share(theme) } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Everyone in the conversation sees it.")
        }
        .alert("Couldn’t change the appearance", isPresented: $failed) {
            Button("OK", role: .cancel) {}
        }
    }

    private func content(_ catalog: AppearanceCatalogRecord, _ appearance: ConversationAppearanceRecord) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                LookPreview(look: appearance.look(for: scheme), core: messenfeur.core, dim: appearance.dim)
                    .padding(.horizontal, 16)
                if appearance.canShare && (!catalog.instagram.isEmpty || loadingInstagram) {
                    GroupHeader(title: "Shared on Instagram", symbol: "arrow.triangle.2.circlepath", detail: "Everyone in the conversation sees it.")
                    Rail {
                        if let instagramDefault = catalog.instagramDefault {
                            ChoiceCard(label: String(localized: "Default"), selected: appearance.sharedTheme == nil && appearance.theme == nil, busy: sharingNow == instagramDefault) {
                                if appearance.sharedTheme != nil { sharing = instagramDefault }
                            } content: { DefaultTile() }
                        }
                        ForEach(catalog.instagram, id: \.id) { theme in
                            // One look at a time: the shared theme shows as chosen only while nothing
                            // on this device replaces it; choosing it again drops local choices.
                            ChoiceCard(label: theme.name, selected: appearance.theme == nil && appearance.sharedTheme == theme.id, busy: sharingNow == theme.id) {
                                if appearance.sharedTheme != theme.id { sharing = theme.id } else { choose(nil, nil, nil) }
                            } content: { LookTile(look: theme.look(for: scheme), icon: theme.icon, core: messenfeur.core) }
                        }
                    }
                }
                GroupHeader(title: "On this device", symbol: nil, detail: nil)
                if !catalog.instagram.isEmpty {
                    RailLabel("Instagram themes")
                    Rail {
                        ForEach(catalog.instagram, id: \.id) { theme in
                            ChoiceCard(label: theme.name, selected: appearance.theme == theme.id) {
                                choose(appearance.theme == theme.id ? nil : theme.id, nil, nil)
                            } content: { LookTile(look: theme.look(for: scheme), icon: theme.icon, core: messenfeur.core) }
                        }
                    }
                }
                RailLabel("Themes")
                Rail {
                    ChoiceCard(label: String(localized: "None"), selected: appearance.theme == "messenfeur:none" || (appearance.theme == nil && appearance.sharedTheme == nil)) {
                        // Over a shared theme, "None" hides it on this device.
                        choose(appearance.sharedTheme == nil ? nil : "messenfeur:none", appearance.palette, appearance.wallpaper)
                    } content: { PlainTile(symbol: "nosign") }
                    ForEach(catalog.themes, id: \.id) { theme in
                        ChoiceCard(label: LookNames.name(theme.id, fallback: theme.name), selected: appearance.theme == theme.id) {
                            choose(theme.id, nil, nil)
                        } content: { LookTile(look: theme.look(for: scheme), icon: nil, core: messenfeur.core) }
                    }
                }
                RailLabel("Bubbles")
                Rail {
                    Swatch(label: String(localized: "Theme"), selected: appearance.palette == nil, check: false) {
                        choose(appearance.theme, nil, appearance.wallpaper)
                    } fill: {
                        Circle().fill(Color(.tertiarySystemFill)).overlay(Image(systemName: "sparkles"))
                    }
                    ForEach(catalog.palettes, id: \.id) { palette in
                        let colors = (scheme == .dark ? palette.dark : palette.light).outgoing.map(\.color)
                        Swatch(label: LookNames.name(palette.id, fallback: palette.name), selected: appearance.palette == palette.id) {
                            choose(appearance.theme, palette.id, appearance.wallpaper)
                        } fill: {
                            Circle().fill(LinearGradient(colors: colors.count > 1 ? colors : colors + colors, startPoint: .top, endPoint: .bottom))
                        }
                    }
                }
                RailLabel("Wallpaper")
                Rail {
                    ChoiceCard(label: String(localized: "Theme"), selected: appearance.wallpaper == nil) {
                        choose(appearance.theme, appearance.palette, nil)
                    } content: { PlainTile(symbol: "sparkles") }
                    PhotosPicker(selection: $photo, matching: .images) {
                        CardFrame(label: String(localized: "Photo"), selected: appearance.wallpaper?.hasPrefix("photo:") == true, busy: false) {
                            if let current = appearance.wallpaper, current.hasPrefix("photo:") {
                                LookTile(look: LookRecord(bubbles: nil, wallpaper: .picture(reference: "wallpaper-image:\(current)", color: 0xFF000000, keepAs: nil)), icon: nil, core: messenfeur.core)
                            } else {
                                PlainTile(symbol: "photo.badge.plus")
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    ForEach(catalog.wallpapers, id: \.id) { option in
                        let wallpaper = scheme == .dark ? option.dark : option.light
                        ChoiceCard(label: LookNames.name(option.id, fallback: option.name), selected: appearance.wallpaper == option.id) {
                            choose(appearance.theme, appearance.palette, option.id)
                        } content: {
                            if let wallpaper {
                                LookTile(look: LookRecord(bubbles: nil, wallpaper: wallpaper), icon: nil, core: messenfeur.core)
                            } else {
                                PlainTile(symbol: "nosign")
                            }
                        }
                    }
                }
                Toggle("Dim the wallpaper", isOn: Binding(get: { appearance.dim }, set: { setDim($0) }))
                    .padding(.horizontal, 20)
                    .padding(.top, 8)
            }
            .padding(.bottom, 24)
        }
    }

    private func reload() async {
        let core = messenfeur.core
        let reference = reference
        if let (loadedCatalog, loadedAppearance) = try? await coreCall({ (try core.appearanceCatalog(), try core.conversationAppearance(reference: reference)) }) {
            catalog = loadedCatalog
            appearance = loadedAppearance
        }
    }

    private func refreshInstagram() async {
        let core = messenfeur.core
        let hasInstagram = (try? await coreCall { try core.accounts() })?.contains { $0.service == .instagram } ?? false
        guard hasInstagram else { return }
        loadingInstagram = true
        _ = try? await coreCall { try core.refreshInstagramThemes(force: false) }
        loadingInstagram = false
        await reload()
    }

    private func choose(_ theme: String?, _ palette: String?, _ wallpaper: String?) {
        let core = messenfeur.core
        let reference = reference
        Task {
            do {
                try await coreCall { try core.setConversationAppearance(reference: reference, theme: theme, palette: palette, wallpaper: wallpaper) }
            } catch {
                failed = true
            }
        }
    }

    private func setDim(_ dim: Bool) {
        let core = messenfeur.core
        let reference = reference
        Task { _ = try? await coreCall { try core.setWallpaperDim(reference: reference, dim: dim) } }
    }

    private func share(_ theme: String) {
        let core = messenfeur.core
        let reference = reference
        sharingNow = theme
        Task {
            do {
                try await coreCall { try core.setSharedTheme(reference: reference, theme: theme) }
            } catch {
                failed = true
            }
            sharingNow = nil
        }
    }

    private func usePhoto(_ item: PhotosPickerItem?) async {
        guard let item, let current = appearance,
              let data = try? await item.loadTransferable(type: Data.self),
              let image = UIImage(data: data) else { return }
        // At most 2000 points on its longest side, as JPEG.
        let longest = max(image.size.width, image.size.height)
        let scale = min(1, 2000 / longest)
        let size = CGSize(width: image.size.width * scale, height: image.size.height * scale)
        let resized = UIGraphicsImageRenderer(size: size).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
        guard let jpeg = resized.jpegData(compressionQuality: 0.86) else { return }
        let core = messenfeur.core
        let reference = reference
        do {
            let id = try await coreCall { try core.addWallpaperPhoto(data: jpeg, mimeType: "image/jpeg") }
            try await coreCall { try core.setConversationAppearance(reference: reference, theme: current.theme, palette: current.palette, wallpaper: id) }
        } catch {
            failed = true
        }
        photo = nil
    }
}

/// A conversation in miniature, with the chosen look.
private struct LookPreview: View {
    let look: LookRecord
    let core: MessenfeurCore
    let dim: Bool

    var body: some View {
        GeometryReader { proxy in
            let frame = proxy.frame(in: .global)
            ZStack {
                if look.wallpaper == nil {
                    Color(.secondarySystemBackground)
                } else {
                    WallpaperView(wallpaper: look.wallpaper, core: core, dim: dim)
                }
                VStack(spacing: 6) {
                    Spacer()
                    bubble("Still on for tonight?", mine: false)
                    bubble("Yes!", mine: true)
                    bubble("I’ll bring dessert", mine: true)
                    bubble("Perfect", mine: false)
                }
                .padding(16)
                .environment(\.gradientSpan, frame)
            }
        }
        .frame(height: 230)
        .clipShape(.rect(cornerRadius: 28, style: .continuous))
    }

    private func bubble(_ text: LocalizedStringKey, mine: Bool) -> some View {
        let shape = RoundedRectangle(cornerRadius: 18, style: .continuous)
        let bubbles = look.bubbles
        return HStack {
            if mine { Spacer(minLength: 40) }
            Text(text)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .foregroundStyle(mine ? (bubbles?.outgoingText.color ?? Color("OnBubbleMine")) : (bubbles?.incomingText.color ?? .primary))
                .background {
                    if mine {
                        BubbleFill(colors: bubbles?.outgoing.map(\.color) ?? [Color("BubbleMine")], shape: shape)
                    } else {
                        shape.fill(bubbles?.incoming.color ?? Color(.tertiarySystemBackground))
                    }
                }
            if !mine { Spacer(minLength: 40) }
        }
    }
}

private struct GroupHeader: View {
    let title: LocalizedStringKey
    let symbol: String?
    let detail: LocalizedStringKey?

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Label {
                Text(title).font(.headline)
            } icon: {
                if let symbol { Image(systemName: symbol).foregroundStyle(.tint) }
            }
            if let detail { Text(detail).font(.footnote).foregroundStyle(.secondary) }
        }
        .padding(.horizontal, 20)
        .padding(.top, 16)
        .accessibilityAddTraits(.isHeader)
    }
}

private struct RailLabel: View {
    let text: LocalizedStringKey
    init(_ text: LocalizedStringKey) { self.text = text }

    var body: some View {
        Text(text).font(.subheadline.weight(.medium)).foregroundStyle(Color.primary.opacity(0.72))
            .padding(.horizontal, 20).padding(.top, 10)
            .accessibilityAddTraits(.isHeader)
    }
}

private struct Rail<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 10) { content }.padding(.horizontal, 16)
        }
    }
}

private struct CardFrame<Content: View>: View {
    let label: String
    let selected: Bool
    let busy: Bool
    @ViewBuilder let content: Content

    var body: some View {
        VStack(spacing: 4) {
            content
                .frame(width: 76, height: 118)
                .clipShape(.rect(cornerRadius: 18, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                        .strokeBorder(Color.accentColor, lineWidth: selected ? 3 : 0)
                }
                .overlay(alignment: .topTrailing) {
                    if busy {
                        ProgressView().padding(6)
                    } else if selected {
                        Image(systemName: "checkmark.circle.fill").symbolRenderingMode(.palette)
                            .foregroundStyle(.white, Color.accentColor).padding(6)
                            .transition(.scale.combined(with: .opacity))
                    }
                }
                .scaleEffect(selected ? 1 : 0.95)
                .animation(.spring(duration: 0.3, bounce: 0.3), value: selected)
            Text(label).font(.caption).lineLimit(1).frame(width: 76)
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }
}

private struct ChoiceCard<Content: View>: View {
    let label: String
    let selected: Bool
    var busy = false
    let action: () -> Void
    @ViewBuilder let content: Content

    init(label: String, selected: Bool, busy: Bool = false, action: @escaping () -> Void, @ViewBuilder content: () -> Content) {
        self.label = label
        self.selected = selected
        self.busy = busy
        self.action = action
        self.content = content()
    }

    var body: some View {
        Button(action: action) { CardFrame(label: label, selected: selected, busy: busy) { content } }
            .buttonStyle(.plain)
    }
}

private struct Swatch<Fill: View>: View {
    let label: String
    let selected: Bool
    var check = true
    let action: () -> Void
    @ViewBuilder let fill: Fill

    init(label: String, selected: Bool, check: Bool = true, action: @escaping () -> Void, @ViewBuilder fill: () -> Fill) {
        self.label = label
        self.selected = selected
        self.check = check
        self.action = action
        self.fill = fill()
    }

    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                fill
                    .frame(width: 52, height: 52)
                    .overlay { if selected && check { Image(systemName: "checkmark").font(.body.weight(.bold)).foregroundStyle(.white) } }
                    .padding(4)
                    .overlay { Circle().strokeBorder(Color.accentColor, lineWidth: selected ? 3 : 0) }
                Text(label).font(.caption).lineLimit(1).frame(width: 64)
            }
        }
        .buttonStyle(.plain)
        .animation(.spring(duration: 0.3), value: selected)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }
}

/// A look in miniature: its wallpaper (or the theme's own picture) and two bubbles.
private struct LookTile: View {
    let look: LookRecord
    let icon: String?
    let core: MessenfeurCore

    var body: some View {
        ZStack(alignment: .bottom) {
            if let icon, let url = URL(string: icon) {
                AsyncImage(url: url) { image in image.resizable().scaledToFill() } placeholder: { Color(.tertiarySystemFill) }
            } else if let wallpaper = look.wallpaper {
                WallpaperView(wallpaper: wallpaper, core: core)
            } else {
                Color(.tertiarySystemFill)
            }
            if let bubbles = look.bubbles {
                VStack(alignment: .leading, spacing: 5) {
                    Capsule().fill(bubbles.incoming.color).frame(width: 34, height: 12)
                    Capsule().fill(LinearGradient(colors: bubbles.outgoing.map(\.color) + bubbles.outgoing.map(\.color), startPoint: .top, endPoint: .bottom))
                        .frame(width: 42, height: 12)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                }
                .padding(8)
            }
        }
    }
}

/// Instagram's own look: its purple-to-blue bubbles on the plain background.
private struct DefaultTile: View {
    var body: some View {
        ZStack(alignment: .bottom) {
            Color(.tertiarySystemFill)
            VStack(alignment: .leading, spacing: 5) {
                Capsule().fill(Color(.systemFill)).frame(width: 34, height: 12)
                Capsule().fill(LinearGradient(colors: [UInt32(0xFFA033FF).color, UInt32(0xFF5865F2).color], startPoint: .top, endPoint: .bottom))
                    .frame(width: 42, height: 12)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
            .padding(8)
        }
    }
}

private struct PlainTile: View {
    let symbol: String

    var body: some View {
        ZStack {
            Color(.tertiarySystemFill)
            Image(systemName: symbol).font(.title3).foregroundStyle(.secondary)
        }
    }
}

/// Names of Messenfeur's themes, palettes and wallpapers in the person's language, by catalog id.
enum LookNames {
    static func name(_ id: String, fallback: String) -> String {
        let key = id.split(separator: ":").last.map(String.init) ?? id
        switch key {
        case "night": return String(localized: "Night")
        case "wave": return String(localized: "Great Wave")
        case "fuji": return String(localized: "Red Fuji")
        case "shower": return String(localized: "Sudden Shower")
        case "fireworks": return String(localized: "Fireworks")
        case "starry": return String(localized: "Starry Night")
        case "lilies": return String(localized: "Water Lilies")
        case "marble": return String(localized: "Blue Marble")
        case "dawn": return String(localized: "Dawn")
        case "aurora": return String(localized: "Aurora")
        case "ember": return String(localized: "Ember")
        case "mist": return String(localized: "Mist")
        case "ocean": return String(localized: "Ocean")
        case "lagoon": return String(localized: "Lagoon")
        case "forest": return String(localized: "Forest")
        case "lime": return String(localized: "Lime")
        case "gold": return String(localized: "Gold")
        case "sunset": return String(localized: "Sunset")
        case "rose": return String(localized: "Rose")
        case "berry": return String(localized: "Berry")
        case "lavender": return String(localized: "Lavender")
        case "graphite": return String(localized: "Graphite")
        case "none": return String(localized: "None")
        default: return fallback
        }
    }
}
