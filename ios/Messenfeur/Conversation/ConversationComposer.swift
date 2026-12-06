import AVFoundation
import MessenfeurCore
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct ConversationComposer: View {
    @Binding var text: String
    @Binding var attachments: [OutgoingMedia]
    let focused: FocusState<Bool>.Binding
    let core: MessenfeurCore
    let reference: ConversationRef
    let service: ServiceKind
    let sending: Bool
    let onSend: () -> Void
    let onError: () -> Void

    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @State private var photos: [PhotosPickerItem] = []
    @State private var loadingPhotos = false
    @State private var showingCamera = false
    @State private var showingStickers = false
    @State private var recorder: AVAudioRecorder?
    @State private var recordingURL: URL?
    @State private var requestingMicrophone = false

    private let maxAttachments = 5
    private var capabilities: ServiceCapabilities { core.capabilities(service: service) }
    private var hasText: Bool { !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    private var canRecord: Bool {
        capabilities.voiceMessages && (service == .signal || service == .instagram || service == .messenger)
    }
    private var hasStickers: Bool { service == .instagram || service == .signal || service == .telegram }
    private var canAddMedia: Bool { capabilities.media && !loadingPhotos && attachments.count < maxAttachments }

    var body: some View {
        VStack(spacing: 8) {
            if !attachments.isEmpty { attachmentStrip }
            GlassEffectContainer(spacing: 6) {
                HStack(alignment: .bottom, spacing: 7) {
                    if capabilities.media && !hasText && recorder == nil {
                        chromeButton("Camera", symbol: "camera.fill") {
                            focused.wrappedValue = false
                            showingCamera = true
                        }
                        .disabled(!canAddMedia || !UIImagePickerController.isSourceTypeAvailable(.camera))
                    }
                    field
                    if recorder != nil {
                        chromeButton("Stop recording", symbol: "stop.fill") { finishRecording(keep: true) }
                    } else if canRecord && !hasText && attachments.isEmpty {
                        chromeButton("Record voice message", symbol: "mic.fill", action: startRecording)
                            .disabled(requestingMicrophone || loadingPhotos)
                    } else {
                        Button(action: onSend) {
                            Image(systemName: "arrow.up")
                                .font(.body.weight(.semibold))
                                .frame(width: 44, height: 44)
                        }
                        .buttonStyle(.glassProminent)
                        .buttonBorderShape(.circle)
                        .accessibilityLabel(Text("Send"))
                        .disabled((!hasText && attachments.isEmpty) || loadingPhotos)
                    }
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.bottom, 8)
        .disabled(sending)
        .onChange(of: photos) { _, selected in
            guard !selected.isEmpty, !loadingPhotos else { return }
            loadingPhotos = true
            Task {
                defer { photos = []; loadingPhotos = false }
                for item in selected.prefix(maxAttachments - attachments.count) {
                    do { attachments.append(try await media(from: item)) }
                    catch { onError() }
                }
            }
        }
        .fullScreenCover(isPresented: $showingCamera) {
            ConversationCamera { image in
                showingCamera = false
                if let image, let jpeg = image.jpegData(compressionQuality: 0.88) {
                    attachments.append(OutgoingMedia(kind: .photo, mimeType: "image/jpeg", fileName: "photo.jpg", data: jpeg,
                        width: image.cgImage.map { UInt32($0.width) }, height: image.cgImage.map { UInt32($0.height) },
                        durationMs: nil, waveform: [], localUri: nil))
                }
            }
            .ignoresSafeArea()
        }
        .sheet(isPresented: $showingStickers) {
            ConversationStickersView(core: core, reference: reference)
        }
        .onDisappear { finishRecording(keep: false) }
    }

    private var field: some View {
        HStack(spacing: 0) {
            if recorder != nil {
                Button("Cancel", systemImage: "xmark") { finishRecording(keep: false) }
                    .labelStyle(.iconOnly)
                    .frame(width: 44, height: 44)
                Label("Recording…", systemImage: "record.circle.fill")
                    .font(.subheadline)
                    .foregroundStyle(.red)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                TextField("Message", text: $text, prompt: Text("Message").foregroundStyle(Color.primary.opacity(0.72)), axis: .vertical)
                    .lineLimit(1...6)
                    .focused(focused)
                    .accessibilityIdentifier("conversation-composer")
                    .padding(.leading, 14)
                    .padding(.trailing, 7)
                    .padding(.vertical, 11)
                    .frame(maxWidth: .infinity, minHeight: 46)
                if hasStickers && !hasText {
                    Button {
                        focused.wrappedValue = false
                        showingStickers = true
                    } label: {
                        Image(systemName: "face.smiling").frame(width: 44, height: 44)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Stickers"))
                }
                if capabilities.media && !hasText {
                    PhotosPicker(selection: $photos, maxSelectionCount: max(1, maxAttachments - attachments.count), selectionBehavior: .ordered, matching: .any(of: [.images, .videos])) {
                        Image(systemName: "photo.on.rectangle").frame(width: 44, height: 44)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Photo library"))
                    .disabled(!canAddMedia)
                    .padding(.trailing, 2)
                }
            }
        }
        .foregroundStyle(.primary)
        .background(Color(uiColor: .secondarySystemBackground).opacity(reduceTransparency ? 1 : 0.92), in: .rect(cornerRadius: 23))
        .glassEffect(.regular, in: .rect(cornerRadius: 23))
    }

    private var attachmentStrip: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                ForEach(attachments.indices, id: \.self) { index in
                    let media = attachments[index]
                    ZStack(alignment: .topTrailing) {
                        Group {
                            if media.kind == .photo, let image = UIImage(data: media.data) {
                                Color.clear.overlay {
                                    Image(uiImage: image).resizable().scaledToFill()
                                }
                            } else {
                                Image(systemName: media.kind == .voice ? "waveform" : "film")
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                            }
                        }
                        .frame(width: 82, height: 74)
                        .background(Color(uiColor: .tertiarySystemFill))
                        .clipShape(.rect(cornerRadius: 12))
                        Button("Remove attachment", systemImage: "xmark.circle.fill") {
                            attachments.remove(at: index)
                        }
                        .labelStyle(.iconOnly)
                        .font(.title3)
                        .frame(width: 44, height: 44)
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(8)
        }
        .scrollIndicators(.hidden)
        .background(Color(uiColor: .secondarySystemBackground), in: .rect(cornerRadius: 18))
    }

    private func chromeButton(_ title: LocalizedStringKey, symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.body.weight(.semibold))
                .frame(width: 44, height: 44)
                .foregroundStyle(.primary)
        }
        .buttonStyle(.plain)
        .background(Color(uiColor: .secondarySystemBackground).opacity(0.86), in: .circle)
        .glassEffect(.regular.interactive(), in: .circle)
        .accessibilityLabel(Text(title))
    }

    private func media(from item: PhotosPickerItem) async throws -> OutgoingMedia {
        if let type = item.supportedContentTypes.first(where: { $0.conforms(to: .movie) }) {
            guard let video = try await item.loadTransferable(type: ComposerVideo.self) else { throw CocoaError(.fileReadCorruptFile) }
            return OutgoingMedia(kind: .video, mimeType: type.preferredMIMEType ?? "video/quicktime",
                fileName: "video.\(type.preferredFilenameExtension ?? "mov")", data: video.data,
                width: nil, height: nil, durationMs: nil, waveform: [], localUri: nil)
        }
        guard let data = try await item.loadTransferable(type: Data.self),
              data.count <= 25_000_000, let image = UIImage(data: data),
              let jpeg = image.jpegData(compressionQuality: 0.88) else { throw CocoaError(.fileReadCorruptFile) }
        return OutgoingMedia(kind: .photo, mimeType: "image/jpeg", fileName: "photo.jpg", data: jpeg,
            width: image.cgImage.map { UInt32($0.width) }, height: image.cgImage.map { UInt32($0.height) },
            durationMs: nil, waveform: [], localUri: nil)
    }

    private func startRecording() {
        guard !requestingMicrophone else { return }
        requestingMicrophone = true
        focused.wrappedValue = false
        Task {
            defer { requestingMicrophone = false }
            guard await AVAudioApplication.requestRecordPermission(), !Task.isCancelled else { onError(); return }
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).appendingPathExtension("m4a")
            do {
                let session = AVAudioSession.sharedInstance()
                try session.setCategory(.playAndRecord, mode: .default, options: .defaultToSpeaker)
                try session.setActive(true)
                let active = try AVAudioRecorder(url: url, settings: [
                    AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44_100, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 64_000,
                ])
                guard active.prepareToRecord() else { throw CocoaError(.fileWriteUnknown) }
                try FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: url.path)
                guard active.record(forDuration: 120) else { throw CocoaError(.fileWriteUnknown) }
                recordingURL = url
                recorder = active
            } catch {
                try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
                try? FileManager.default.removeItem(at: url)
                onError()
            }
        }
    }

    private func finishRecording(keep: Bool) {
        guard let recorder, let url = recordingURL else { return }
        let duration = UInt64(recorder.currentTime * 1_000)
        recorder.stop()
        self.recorder = nil
        recordingURL = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        defer { try? FileManager.default.removeItem(at: url) }
        guard keep else { return }
        guard let data = try? Data(contentsOf: url), !data.isEmpty else { onError(); return }
        attachments.append(OutgoingMedia(kind: .voice, mimeType: "audio/mp4", fileName: "voice.m4a", data: data,
            width: nil, height: nil, durationMs: duration, waveform: [], localUri: nil))
    }
}

private struct ComposerVideo: Transferable {
    let data: Data

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .movie) { file in
            let size = try file.file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size > 0 && size <= 25_000_000 else { throw CocoaError(.fileReadCorruptFile) }
            return ComposerVideo(data: try Data(contentsOf: file.file))
        }
    }
}

private struct ConversationCamera: UIViewControllerRepresentable {
    let onFinish: (UIImage?) -> Void

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(onFinish: onFinish) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let onFinish: (UIImage?) -> Void
        init(onFinish: @escaping (UIImage?) -> Void) { self.onFinish = onFinish }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { onFinish(nil) }
        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            onFinish(info[.originalImage] as? UIImage)
        }
    }
}
