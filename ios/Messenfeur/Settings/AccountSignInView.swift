import CoreImage.CIFilterBuiltins
import MessenfeurCore
import SwiftUI

struct AccountSignInView: View {
    let core: MessenfeurCore
    let service: ServiceKind
    @Environment(\.dismiss) private var dismiss
    @State private var metaStep: LoginStepRecord?
    @State private var telegramStep: TelegramLoginStep?
    @State private var linkCode: String?
    @State private var pairingCode: String?
    @State private var values: [String: String] = [:]
    @State private var input = ""
    @State private var busy = false
    @State private var failed = false
    @State private var detail: String?
    @State private var task: Task<Void, Never>?
    @State private var finished = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    switch service {
                    case .instagram, .messenger: metaContent
                    case .signal, .whatsApp: linkContent
                    case .telegram: telegramContent
                    case .sms: EmptyView()
                    }
                }
                if busy { ProgressView() }
                if failed {
                    Section {
                        Text(detail ?? String(localized: "Couldn’t connect the account"))
                            .foregroundStyle(.secondary)
                        Button("Retry") { begin() }.disabled(busy)
                    }
                }
            }
            .navigationTitle(service.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
            .task {
                if service == .instagram || service == .messenger || service == .telegram { begin() }
            }
            .onDisappear(perform: cancel)
        }
        .privacySensitive()
    }

    @ViewBuilder private var metaContent: some View {
        if let step = metaStep {
            if !step.instructions.isEmpty { Text(step.instructions) }
            switch step.kind {
            case "user_input":
                ForEach(step.fields, id: \.id) { field in
                    let value = Binding(get: { values[field.id] ?? field.defaultValue }, set: { values[field.id] = $0 })
                    if field.kind == "select" {
                        ForEach(field.options, id: \.value) { option in
                            Button(option.label) { advanceMeta([field.id: option.value]) }.disabled(busy)
                        }
                    } else if field.kind == "password" {
                        SecureField(field.name, text: value)
                            .textContentType(.password)
                            .disabled(busy)
                    } else {
                        TextField(field.name, text: value)
                            .textContentType(field.kind == "username" ? .username : field.kind == "2fa_code" ? .oneTimeCode : nil)
                            .keyboardType(field.kind == "email" ? .emailAddress : field.kind == "phone_number" ? .phonePad : .default)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .disabled(busy)
                    }
                }
                let typed = step.fields.filter { $0.kind != "select" }
                if !typed.isEmpty || step.fields.isEmpty {
                    Button("Continue") {
                        advanceMeta(Dictionary(uniqueKeysWithValues: typed.map { field in
                            (field.id, values[field.id] ?? field.defaultValue)
                        }))
                    }
                    .disabled(busy || typed.contains { !$0.optional && (values[$0.id] ?? $0.defaultValue).isEmpty })
                }
            case "display_and_wait":
                if let payload = step.displayData {
                    if step.displayKind == "qr" { AccountLinkCode(code: payload) }
                    else if step.displayKind == "code" || step.displayKind == "emoji" { Text(payload).font(.title.monospaced()) }
                }
                Button("Check again") { advanceMeta([:]) }.disabled(busy)
            default:
                Text("Complete this step in the service’s app, then try again.")
            }
        }
    }

    @ViewBuilder private var linkContent: some View {
        if let linkCode {
            Text("Scan this code from Linked devices on another screen.")
            AccountLinkCode(code: linkCode)
        } else if let pairingCode {
            Text("Enter this code in WhatsApp under Linked devices.")
            Text(pairingCode).font(.title.monospaced()).textSelection(.enabled)
        } else {
            Button("Link with a QR code") { begin() }.disabled(busy)
            if service == .whatsApp {
                TextField("Phone number", text: $input).keyboardType(.phonePad).textContentType(.telephoneNumber)
                    .disabled(busy)
                Button("Link with a phone number") { begin(phone: input) }
                    .disabled(busy || input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
    }

    @ViewBuilder private var telegramContent: some View {
        switch telegramStep {
        case .phoneNumber:
            TextField("Phone number", text: $input).keyboardType(.phonePad).textContentType(.telephoneNumber)
            Button("Continue") { let value = input; telegram { try core.telegramLoginPhone(phoneNumber: value) } }
                .disabled(busy || input.isEmpty)
        case .code(let inApp, _):
            Text(inApp ? "Enter the code from Telegram." : "Enter the code sent by SMS.")
            TextField("Verification code", text: $input).keyboardType(.numberPad).textContentType(.oneTimeCode)
            Button("Continue") { let value = input; telegram { try core.telegramLoginCode(code: value) } }
                .disabled(busy || input.isEmpty)
            Button("Resend code") { telegram { try core.telegramLoginResend() } }.disabled(busy)
        case .password(let hint):
            if !hint.isEmpty { Text(hint).foregroundStyle(.secondary) }
            SecureField("Password", text: $input).textContentType(.password)
            Button("Continue") { let value = input; telegram { try core.telegramLoginPassword(password: value) } }
                .disabled(busy || input.isEmpty)
        case .unsupported:
            Text("Complete this step in the service’s app, then try again.")
        default: EmptyView()
        }
    }

    private func begin(phone: String? = nil) {
        switch service {
        case .instagram, .messenger: advanceMeta([:])
        case .signal: linkSignal()
        case .whatsApp: linkWhatsApp(phone: phone)
        case .telegram: telegram { try core.telegramLoginBegin() }
        case .sms: break
        }
    }

    private func advanceMeta(_ input: [String: String]) {
        let service = service
        let core = core
        run {
            let progress = try await coreCall {
                try service == .instagram ? core.instagramLogin(input: input) : core.messengerLogin(input: input)
            }
            guard !Task.isCancelled else {
                _ = try? await coreCall {
                    if service == .instagram { core.instagramLoginCancel() } else { core.messengerLoginCancel() }
                }
                return
            }
            values = [:]
            switch progress {
            case .step(let step): metaStep = step
            case .complete: complete()
            }
        }
    }

    private func linkSignal() {
        let core = core
        run {
            let code = try await coreCall { try core.signalLinkBegin(deviceName: "Messenfeur iOS") }
            guard !Task.isCancelled else { _ = try? await coreCall { core.signalLinkCancel() }; return }
            linkCode = code
            _ = try await coreCall { try core.signalLinkFinish() }
            guard !Task.isCancelled else { return }
            complete()
        }
    }

    private func linkWhatsApp(phone: String?) {
        let core = core
        run {
            var step = try await coreCall { try core.whatsappLinkBegin(phoneNumber: phone) }
            guard !Task.isCancelled else { _ = try? await coreCall { core.whatsappLinkCancel() }; return }
            while !Task.isCancelled {
                switch step {
                case .qr(let code): linkCode = code
                case .pairingCode(let code): pairingCode = code
                case .linked: complete(); return
                case .failed: failed = true; return
                }
                step = try await coreCall { core.whatsappLinkWait() }
            }
        }
    }

    private func telegram(_ operation: @escaping @Sendable () throws -> TelegramLoginStep) {
        run {
            let step = try await coreCall(operation)
            guard !Task.isCancelled else { _ = try? await coreCall { core.telegramLoginCancel() }; return }
            self.input = ""
            if case .done = step { complete() } else { telegramStep = step }
        }
    }

    private func run(_ operation: @escaping @MainActor () async throws -> Void) {
        guard !busy else { return }
        busy = true
        failed = false
        detail = nil
        task = Task {
            defer { busy = false }
            do { try await operation() }
            catch {
                guard !Task.isCancelled else { return }
                linkCode = nil
                pairingCode = nil
                values = values.filter { entry in metaStep?.fields.first(where: { $0.id == entry.key })?.kind != "password" }
                if case CoreError.Login(let reason) = error, service == .instagram || service == .messenger { detail = reason }
                failed = true
            }
        }
    }

    private func complete() {
        finished = true
        dismiss()
    }

    private func cancel() {
        task?.cancel()
        guard !finished else { return }
        let service = service
        let core = core
        Task.detached {
            switch service {
            case .instagram: core.instagramLoginCancel()
            case .messenger: core.messengerLoginCancel()
            case .signal: core.signalLinkCancel()
            case .whatsApp: core.whatsappLinkCancel()
            case .telegram: core.telegramLoginCancel()
            case .sms: break
            }
        }
    }
}

private struct AccountLinkCode: View {
    let code: String
    private var image: UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(code.utf8)
        filter.correctionLevel = "M"
        guard let matrix = filter.outputImage?.transformed(by: .init(scaleX: 9, y: 9)),
              let bitmap = CIContext().createCGImage(matrix, from: matrix.extent) else { return nil }
        return UIImage(cgImage: bitmap)
    }

    var body: some View {
        if let image {
            Image(uiImage: image)
                .interpolation(.none)
                .resizable().scaledToFit()
                .frame(maxWidth: 250)
                .padding(14)
                .background(.white, in: .rect(cornerRadius: 16))
                .frame(maxWidth: .infinity)
                .accessibilityLabel(Text("Linking QR code"))
            ShareLink(item: Image(uiImage: image), preview: SharePreview(Text("Linking QR code"), image: Image(uiImage: image))) {
                Label("Share QR code", systemImage: "square.and.arrow.up")
            }
        }
    }
}
