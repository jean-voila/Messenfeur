import AVKit
import MessenfeurCore
import SwiftUI

extension InstagramShareKind {
    var title: LocalizedStringKey {
        switch self {
        case .post: "Instagram post"
        case .reel: "Instagram reel"
        case .story: "Instagram story"
        case .shared: "Instagram share"
        }
    }

    var symbol: String {
        switch self {
        case .post: "photo.on.rectangle"
        case .reel: "play.rectangle"
        case .story: "circle.dashed"
        case .shared: "link"
        }
    }
}

struct PresentedInstagramShare: Identifiable {
    let link: InstagramShareLink
    var id: String { link.url }
}

private enum ViewerPalette {
    static let background = Color(red: 0.078, green: 0.078, blue: 0.098)
    static let panel = Color(red: 0.133, green: 0.133, blue: 0.161)
    static let line = Color(red: 0.235, green: 0.235, blue: 0.270)
    static let secondary = Color(red: 0.769, green: 0.761, blue: 0.808)
    static let accent = Color(red: 0.89, green: 0.863, blue: 1)
    static let ink = Color(red: 0.157, green: 0.129, blue: 0.231)
}

private extension InstagramShareKind {
    var placeholderAspect: CGFloat { self == .story || self == .reel ? 9 / 16 : 1 }
}

struct InstagramShareView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let core: MessenfeurCore
    let accountId: String
    let link: InstagramShareLink

    @State private var state = LoadState.loading
    @State private var attempt = 0

    private enum LoadState {
        case loading
        case unavailable
        case failed
        case ready(InstagramSharedMedia)
    }

    var body: some View {
        VStack(spacing: 0) {
            switch state {
            case .loading:
                standby { ProgressView().tint(ViewerPalette.accent) }
            case .unavailable:
                standby { retryView("This share is no longer available or your account cannot access it.") }
            case .failed:
                standby { retryView("This media could not be loaded") }
            case .ready(let media):
                SharedMediaPages(media: media, onClose: { dismiss() }) { attempt += 1 }
            }
        }
        .padding(.top, 6)
        .padding(.bottom, 12)
        .foregroundStyle(.white)
        .background(ViewerPalette.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .task(id: attempt) { await load() }
    }

    @ViewBuilder
    private func standby<Content: View>(@ViewBuilder content: @escaping () -> Content) -> some View {
        ViewerHeader(kind: link.kind, author: "", position: nil) { dismiss() }
        ShareStage(aspect: link.kind.placeholderAspect, content: content)
    }

    private func load() async {
        state = .loading
        let core = core
        let accountId = accountId
        let url = link.url
        let result: LoadState
        do {
            let media = try await coreCall { try core.loadInstagramShare(accountId: accountId, url: url) }
            if let media, !media.items.isEmpty {
                result = .ready(media)
            } else {
                result = .unavailable
            }
        } catch {
            result = .failed
        }
        guard !Task.isCancelled else { return }
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) { state = result }
    }

    private func retryView(_ label: LocalizedStringKey) -> some View {
        ViewerRetry(label: label) { attempt += 1 }
    }
}

private struct SharedMediaPages: View {
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let media: InstagramSharedMedia
    let onClose: () -> Void
    let onRetry: () -> Void

    @State private var selection: Int
    @State private var playback: SharePlayback?
    @State private var captionOpen = false
    @State private var photoAspects: [String: CGFloat] = [:]

    init(media: InstagramSharedMedia, onClose: @escaping () -> Void, onRetry: @escaping () -> Void) {
        self.media = media
        self.onClose = onClose
        self.onRetry = onRetry
        _selection = State(initialValue: min(Int(media.initialIndex), media.items.count - 1))
    }

    var body: some View {
        let position = media.items.count > 1 ? "\(selection + 1) / \(media.items.count)" : nil
        VStack(spacing: 0) {
            ViewerHeader(kind: media.kind, author: media.author, position: position, onClose: onClose)
            let aspect = activePlayback?.aspect ?? photoAspects[media.items[selection].url] ?? media.kind.placeholderAspect
            ViewerStageLayout(aspect: aspect) {
                TabView(selection: $selection) {
                    ForEach(Array(media.items.enumerated()), id: \.offset) { index, item in
                        page(item, index: index)
                            .tag(index)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))

                VStack(spacing: 0) {
                    if activePlayback?.failed == false || !media.caption.isEmpty {
                        ViewerDock(
                            playback: activePlayback.flatMap { $0.failed ? nil : $0 },
                            caption: media.caption,
                            onCaption: { captionOpen = true }
                        )
                    }
                }
            }
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.22), value: aspect)
        }
        .task(id: selection) { await playSelectedVideo() }
        .onChange(of: phase) { _, value in
            if value != .active { playback?.player.pause() }
        }
        .sheet(isPresented: $captionOpen) {
            CaptionSheet(author: media.author, caption: media.caption)
        }
    }

    @ViewBuilder
    private func page(_ item: InstagramSharedMediaItem, index: Int) -> some View {
        if let url = URL(string: item.url) {
            if item.video {
                if index == selection, let active = activePlayback {
                    videoStage(active)
                } else {
                    ShareStage(aspect: media.kind.placeholderAspect) { ProgressView().tint(ViewerPalette.accent) }
                }
            } else {
                SharePhoto(url: url, kind: media.kind, onRetry: onRetry) {
                    photoAspects[item.url] = $0
                }
            }
        } else {
            ShareStage(aspect: media.kind.placeholderAspect) {
                ViewerRetry(label: "This media could not be loaded", onRetry: onRetry)
            }
        }
    }

    private func playSelectedVideo() async {
        let item = media.items[selection]
        guard item.video, let url = URL(string: item.url) else {
            playback = nil
            return
        }
        let active = SharePlayback(url: url, loop: media.kind == .reel)
        playback = active
        defer { active.player.pause() }
        if phase == .active { active.player.play() }
        while !Task.isCancelled {
            active.refresh()
            do { try await Task.sleep(for: .milliseconds(150)) } catch { return }
        }
    }

    private var activePlayback: SharePlayback? {
        guard let playback, playback.url.absoluteString == media.items[selection].url else { return nil }
        return playback
    }

    @ViewBuilder
    private func videoStage(_ playback: SharePlayback) -> some View {
        if playback.failed {
            ShareStage(aspect: media.kind.placeholderAspect) {
                ViewerRetry(label: "This media could not be loaded", onRetry: onRetry)
            }
        } else if let aspect = playback.aspect {
            ShareStage(aspect: aspect) {
                ZoomableMedia(media: .video(playback.player), label: media.kind.title)
            }
        } else {
            ShareStage(aspect: media.kind.placeholderAspect) { ProgressView().tint(ViewerPalette.accent) }
        }
    }
}

private struct ViewerHeader: View {
    let kind: InstagramShareKind
    let author: String
    let position: String?
    let onClose: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            ViewerButton(symbol: "xmark", label: "Close", action: onClose)
            VStack(alignment: .leading, spacing: 3) {
                if !author.isEmpty {
                    Text(verbatim: "@\(author)").font(.headline).lineLimit(1)
                }
                Label { Text(kind.title) } icon: { Image(systemName: kind.symbol) }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(ViewerPalette.secondary)
            }
            Spacer(minLength: 4)
            if let position {
                Text(position)
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundStyle(ViewerPalette.secondary)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 6)
                    .background(ViewerPalette.panel, in: Capsule())
            }
        }
        .padding(.horizontal, 16)
    }
}

private struct ViewerButton: View {
    let symbol: String
    let label: LocalizedStringKey
    var emphasized = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(emphasized ? ViewerPalette.ink : .white)
                .frame(width: 44, height: 44)
                .background(emphasized ? ViewerPalette.accent : ViewerPalette.panel, in: Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(label))
    }
}

private struct ViewerRetry: View {
    let label: LocalizedStringKey
    let onRetry: () -> Void

    var body: some View {
        VStack(spacing: 8) {
            Text(label)
                .font(.subheadline)
                .foregroundStyle(ViewerPalette.secondary)
                .multilineTextAlignment(.center)
            Button("Retry", action: onRetry).tint(ViewerPalette.accent)
        }
        .padding(18)
    }
}

/// Measures the controls first so short clips keep them within reach of the frame.
private struct ViewerStageLayout: Layout {
    var aspect: CGFloat

    var animatableData: CGFloat {
        get { aspect }
        set { aspect = newValue }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        proposal.replacingUnspecifiedDimensions()
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let width = bounds.width
        let dock = subviews[1].sizeThatFits(ProposedViewSize(width: width, height: nil))
        let frameWidth = max(0, min(width - 32, 960))
        let frameHeight = frameWidth / max(0.15, min(aspect, 7)) + 24
        let mediaHeight = max(0, min(bounds.height - dock.height, frameHeight))
        let top = bounds.minY + max(0, bounds.height - mediaHeight - dock.height) / 2

        subviews[0].place(at: CGPoint(x: bounds.minX, y: top), proposal: ProposedViewSize(width: width, height: mediaHeight))
        subviews[1].place(at: CGPoint(x: bounds.midX, y: top + mediaHeight), anchor: .top, proposal: ProposedViewSize(width: width, height: dock.height))
    }
}

private struct ShareStage<Content: View>: View {
    let aspect: CGFloat
    @ViewBuilder let content: () -> Content

    var body: some View {
        GeometryReader { geometry in
            let ratio = max(0.15, min(aspect, 7))
            let width = min(geometry.size.width, geometry.size.height * ratio, 960)
            let shape = RoundedRectangle(cornerRadius: 24)
            content()
                .frame(width: width, height: width / ratio)
                .background(ViewerPalette.panel)
                .clipShape(shape)
                .overlay { shape.strokeBorder(ViewerPalette.line, lineWidth: 1).allowsHitTesting(false) }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }
}

private struct ZoomableMedia: View {
    let media: InstagramZoomCanvas.Media
    let label: LocalizedStringKey
    @State private var zoomed = false
    @State private var zoomRequest = 0

    var body: some View {
        InstagramZoomCanvas(media: media, zoomRequest: zoomRequest, zoomed: $zoomed)
            .accessibilityLabel(Text(label))
            .overlay(alignment: .bottomTrailing) {
                ViewerButton(
                    symbol: zoomed ? "minus.magnifyingglass" : "plus.magnifyingglass",
                    label: zoomed ? "Reset zoom" : "Zoom in"
                ) { zoomRequest += 1 }
                .padding(8)
            }
    }
}

private struct ViewerDock: View {
    let playback: SharePlayback?
    let caption: String
    let onCaption: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 22)
        VStack(spacing: 0) {
            if let playback { PlaybackControls(playback: playback) }
            if !caption.isEmpty {
                if playback != nil {
                    Rectangle()
                        .fill(ViewerPalette.line)
                        .frame(height: 1)
                        .padding(.horizontal, 14)
                        .accessibilityHidden(true)
                }
                Button(action: onCaption) {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Caption").font(.caption.weight(.semibold)).foregroundStyle(ViewerPalette.accent)
                            Text(caption).font(.subheadline).foregroundStyle(ViewerPalette.secondary).lineLimit(2)
                        }
                        Spacer(minLength: 4)
                        Image(systemName: "arrow.up.left.and.arrow.down.right")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(ViewerPalette.accent)
                            .accessibilityHidden(true)
                    }
                    .multilineTextAlignment(.leading)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityHint(Text("Read the full caption"))
            }
        }
        .frame(maxWidth: 560)
        .background(ViewerPalette.panel, in: shape)
        .overlay { shape.strokeBorder(ViewerPalette.line, lineWidth: 1).allowsHitTesting(false) }
        .padding(.horizontal, 16)
    }
}

private struct CaptionSheet: View {
    @Environment(\.dismiss) private var dismiss
    let author: String
    let caption: String

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .center) {
                Text("Caption").font(.title2.weight(.semibold))
                Spacer()
                ViewerButton(symbol: "xmark", label: "Close") { dismiss() }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    if !author.isEmpty {
                        Text(verbatim: "@\(author)").font(.subheadline.weight(.semibold)).foregroundStyle(ViewerPalette.accent)
                    }
                    Text(caption).font(.body).textSelection(.enabled)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(24)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(ViewerPalette.background)
    }
}

private struct SharePhoto: View {
    let url: URL
    let kind: InstagramShareKind
    let onRetry: () -> Void
    let onAspectResolved: (CGFloat) -> Void

    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        let aspect = image.map { $0.size.width / max(1, $0.size.height) } ?? kind.placeholderAspect
        ShareStage(aspect: aspect) {
            if let image {
                ZoomableMedia(media: .image(image), label: kind.title)
            } else if failed {
                ViewerRetry(label: "This media could not be loaded", onRetry: onRetry)
            } else {
                ProgressView().tint(ViewerPalette.accent)
            }
        }
        .task(id: url) {
            let session = URLSession(configuration: .ephemeral)
            defer { session.finishTasksAndInvalidate() }
            do {
                let (bytes, response) = try await session.data(from: url)
                guard !Task.isCancelled else { return }
                if let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                   let decoded = UIImage(data: bytes) {
                    image = decoded
                    if decoded.size.height > 0 { onAspectResolved(decoded.size.width / decoded.size.height) }
                } else {
                    failed = true
                }
            } catch {
                if !Task.isCancelled { failed = true }
            }
        }
    }
}

@Observable @MainActor
private final class SharePlayback {
    let url: URL
    let player: AVPlayer
    private let looper: AVPlayerLooper?
    var playing = false
    var position = 0.0
    var duration = 0.0
    var aspect: CGFloat?
    var failed = false

    init(url: URL, loop: Bool) {
        self.url = url
        let item = AVPlayerItem(url: url)
        if loop {
            let queue = AVQueuePlayer()
            looper = AVPlayerLooper(player: queue, templateItem: item)
            player = queue
        } else {
            player = AVPlayer(playerItem: item)
            looper = nil
        }
    }

    func refresh() {
        let item = player.currentItem
        failed = player.status == .failed || item?.status == .failed || looper?.status == .failed
        playing = player.timeControlStatus != .paused
        let current = player.currentTime().seconds
        let length = item?.duration.seconds ?? 0
        if current.isFinite { position = max(0, current) }
        if length.isFinite { duration = max(0, length) }
        if let size = item?.presentationSize, size.width > 0, size.height > 0 {
            aspect = size.width / size.height
        }
    }

    func seek(_ seconds: Double) {
        position = seconds
        player.seek(to: CMTime(seconds: seconds, preferredTimescale: 600))
    }

    func toggle() {
        if player.timeControlStatus == .paused {
            if duration > 0, position >= duration - 0.1 { seek(0) }
            player.play()
        } else {
            player.pause()
        }
        refresh()
    }
}

private struct PlaybackControls: View {
    let playback: SharePlayback
    @State private var scrub: Double?
    @State private var scrubbing = false

    var body: some View {
        let position = scrub ?? playback.position
        HStack(spacing: 10) {
            ViewerButton(
                symbol: playback.playing ? "pause.fill" : "play.fill",
                label: playback.playing ? "Pause" : "Play",
                emphasized: true,
                action: playback.toggle
            )
            Slider(
                value: Binding(get: { position }, set: { value in
                    if scrubbing { scrub = value } else { playback.seek(value) }
                }),
                in: 0...max(playback.duration, 1),
                onEditingChanged: { editing in
                    scrubbing = editing
                    if !editing, let value = scrub {
                        playback.seek(value)
                        scrub = nil
                    }
                }
            )
            .tint(ViewerPalette.accent)
            .disabled(playback.duration == 0)
            .accessibilityLabel(Text("Playback position"))
            Text("\(time(position)) / \(time(playback.duration))")
                .font(.caption2.monospacedDigit())
                .foregroundStyle(ViewerPalette.secondary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 4)
    }

    private func time(_ seconds: Double) -> String {
        let value = Int(seconds)
        return String(format: "%d:%02d", value / 60, value % 60)
    }
}
