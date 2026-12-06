import MessenfeurCore
import SwiftUI

extension UInt32 {
    /// An ARGB color from the core.
    var color: Color {
        Color(
            .sRGB,
            red: Double((self >> 16) & 0xFF) / 255,
            green: Double((self >> 8) & 0xFF) / 255,
            blue: Double(self & 0xFF) / 255,
            opacity: Double((self >> 24) & 0xFF) / 255
        )
    }
}

extension ConversationAppearanceRecord {
    func look(for scheme: ColorScheme) -> LookRecord { scheme == .dark ? dark : light }
}

extension ThemeRecord {
    func look(for scheme: ColorScheme) -> LookRecord { scheme == .dark ? dark : light }
}

/// The area the account's bubble gradient spans, in global coordinates: the screen in a
/// conversation, the card in a preview. A bubble shows the part of the gradient behind it, as on
/// Instagram.
private struct GradientSpanKey: EnvironmentKey {
    static let defaultValue: CGRect? = nil
}

/// The bubble colors of a themed conversation; `nil` for the app's own.
private struct BubbleColorsKey: EnvironmentKey {
    static let defaultValue: BubbleColorsRecord? = nil
}

extension EnvironmentValues {
    var bubbleColors: BubbleColorsRecord? {
        get { self[BubbleColorsKey.self] }
        set { self[BubbleColorsKey.self] = newValue }
    }

    var gradientSpan: CGRect? {
        get { self[GradientSpanKey.self] }
        set { self[GradientSpanKey.self] = newValue }
    }
}

/// Fills a bubble with the account's colors: one color, or the part of the gradient behind it.
struct BubbleFill<S: Shape>: View {
    let colors: [Color]
    let shape: S
    @Environment(\.gradientSpan) private var span

    var body: some View {
        if colors.count < 2 {
            shape.fill(colors.first ?? .clear)
        } else {
            GeometryReader { proxy in
                let frame = proxy.frame(in: .global)
                let area = span ?? frame
                LinearGradient(colors: colors, startPoint: .top, endPoint: .bottom)
                    .frame(width: frame.width, height: max(area.height, 1))
                    .offset(y: area.minY - frame.minY)
            }
            .clipShape(shape)
        }
    }
}

/// What is drawn behind the messages, as the theme gives it or under a veil with `dim`. Theme
/// backgrounds from a link are kept by the core once loaded.
struct WallpaperView: View {
    let wallpaper: WallpaperRecord?
    let core: MessenfeurCore
    /// A veil behind the messages; off, the wallpaper shows as the theme gives it.
    var dim = false
    @Environment(\.colorScheme) private var scheme
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            switch wallpaper {
            case .none:
                Color(.systemBackground)
            case .color(let color):
                color.color
            case .gradient(let colors):
                LinearGradient(colors: colors.map(\.color), startPoint: .top, endPoint: .bottom)
            case .picture(let reference, let color, _):
                color.color
                if let image {
                    Color.clear.overlay {
                        GeometryReader { proxy in
                            Image(uiImage: image)
                                .resizable()
                                .scaledToFill()
                                .frame(width: proxy.size.width, height: proxy.size.height)
                                .clipped()
                        }
                    }
                }
                if dim {
                    (scheme == .dark ? Color.black.opacity(0.5) : Color.white.opacity(0.3))
                        .accessibilityHidden(true)
                }
                Color.clear.task(id: reference) { await load() }
            }
        }
        .animation(.easeInOut(duration: 0.3), value: image != nil)
    }

    private func load() async {
        guard case .picture(let reference, _, let keepAs) = wallpaper else { return }
        image = nil
        if reference.hasPrefix("asset:") {
            let path = String(reference.dropFirst("asset:".count))
            let name = (path as NSString).deletingPathExtension
            if let url = Bundle.main.url(forResource: (name as NSString).lastPathComponent, withExtension: "jpg", subdirectory: "wallpapers") {
                image = UIImage(contentsOfFile: url.path)
            }
        } else if reference.hasPrefix("https://"), let url = URL(string: reference) {
            guard let (data, _) = try? await URLSession.shared.data(from: url) else { return }
            image = UIImage(data: data)
            if let keepAs, image != nil {
                let core = core
                _ = try? await coreCall { try core.keepWallpaperImage(id: keepAs, data: data, mimeType: "image/jpeg") }
            }
        } else {
            let core = core
            if let data = try? await coreCall({ try core.loadMedia(reference: reference) }) {
                image = UIImage(data: data)
            }
        }
    }
}
