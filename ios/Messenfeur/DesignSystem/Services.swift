import MessenfeurCore
import SwiftUI

extension ServiceKind {
    var name: LocalizedStringResource {
        switch self {
        case .instagram: "Instagram"
        case .messenger: "Messenger"
        case .signal: "Signal"
        case .telegram: "Telegram"
        case .whatsApp: "WhatsApp"
        case .sms: "SMS"
        }
    }

    var color: Color {
        switch self {
        case .instagram: Color("ServiceInstagram")
        case .messenger: Color(red: 0x00 / 255, green: 0x84 / 255, blue: 0xFF / 255)
        case .signal: Color("ServiceSignal")
        case .telegram: Color(red: 0x2A / 255, green: 0xAB / 255, blue: 0xEE / 255)
        case .whatsApp: Color(red: 0x1D / 255, green: 0xAA / 255, blue: 0x61 / 255)
        case .sms: Color("ServiceSms")
        }
    }

    var glyph: Image {
        switch self {
        case .instagram: Image("ServiceGlyphInstagram")
        case .messenger: Image(systemName: "bolt.horizontal.circle.fill")
        case .signal: Image("ServiceGlyphSignal")
        case .telegram: Image(systemName: "paperplane.fill")
        case .whatsApp: Image(systemName: "phone.bubble.fill")
        case .sms: Image(systemName: "message.fill")
        }
    }
}

extension ConversationRef {
    var service: ServiceKind? {
        switch accountId.split(separator: ":", maxSplits: 1).first {
        case "instagram": .instagram
        case "messenger": .messenger
        case "signal": .signal
        case "telegram": .telegram
        case "whatsapp": .whatsApp
        case "sms": .sms
        default: nil
        }
    }
}

extension ParticipantRecord {
    var label: String { displayName ?? handle ?? remoteId }
}

/// Small round mark naming a service.
struct ServiceBadge: View {
    let service: ServiceKind
    var size: CGFloat = 18

    var body: some View {
        Circle()
            .fill(service.color)
            .frame(width: size, height: size)
            .overlay {
                service.glyph
                    .resizable()
                    .scaledToFit()
                    .foregroundStyle(.white)
                    .padding(size * 0.2)
            }
            .accessibilityHidden(true)
    }
}

/// Initials on a tinted shape: a circle for direct conversations, a rounded square for groups.
struct ConversationAvatar: View {
    let name: String
    let service: ServiceKind?
    let isGroup: Bool
    var size: CGFloat = 52
    /// An SF Symbol drawn instead of the initials, like the note of Signal's Note to Self.
    var symbol: String? = nil

    var body: some View {
        let shape = isGroup ? AnyShape(RoundedRectangle(cornerRadius: size * 0.32, style: .continuous)) : AnyShape(Circle())
        shape
            .fill(tint.gradient)
            .frame(width: size, height: size)
            .overlay {
                if let symbol {
                    Image(systemName: symbol)
                        .font(.system(size: size * 0.38))
                        .foregroundStyle(.white)
                } else if initials.isEmpty {
                    Image(systemName: isGroup ? "person.2.fill" : "person.fill")
                        .font(.system(size: size * 0.38))
                        .foregroundStyle(.white)
                } else {
                    Text(initials)
                        .font(.system(size: size * 0.38, weight: .semibold, design: .rounded))
                        .foregroundStyle(.white)
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if let service {
                    ServiceBadge(service: service, size: size * 0.38)
                        .overlay(Circle().stroke(Color(.systemBackground), lineWidth: 2))
                        .offset(x: 2, y: 2)
                }
            }
            .accessibilityHidden(true)
    }

    private var initials: String {
        name.split(whereSeparator: { $0 == " " || $0 == "-" || $0 == "_" })
            .compactMap { word in word.first(where: \.isLetter).map { String($0).uppercased() } }
            .prefix(2)
            .joined()
    }

    private var tint: Color {
        let palette: [Color] = [.indigo, .teal, .orange, .pink, .mint, .purple, .brown]
        let hash = name.unicodeScalars.reduce(0) { ($0 &* 31 &+ Int($1.value)) & 0x7fffffff }
        return palette[hash % palette.count]
    }
}
