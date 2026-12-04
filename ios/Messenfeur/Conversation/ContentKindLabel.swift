import MessenfeurCore

extension ContentKind {
    /// What a message or an attachment is, in the person's language.
    var label: String {
        switch self {
        case .text, .other: String(localized: "Message")
        case .photo: String(localized: "Photo")
        case .video: String(localized: "Video")
        case .voice: String(localized: "Voice message")
        case .audio: String(localized: "Audio")
        case .gif: String(localized: "GIF")
        case .sticker: String(localized: "Sticker")
        case .link: String(localized: "Shared content")
        case .file: String(localized: "Attachment")
        case .ephemeralPhoto: String(localized: "Ephemeral photo")
        case .ephemeralVideo: String(localized: "Ephemeral video")
        case .poll: String(localized: "Poll")
        case .call: String(localized: "Call")
        case .payment: String(localized: "Payment")
        case .event: String(localized: "Event")
        case .notice: String(localized: "Event")
        }
    }

    var systemImage: String {
        switch self {
        case .photo: "photo"
        case .video: "video"
        case .voice: "waveform"
        case .audio: "music.note"
        case .gif, .sticker: "face.smiling"
        case .link: "link"
        case .ephemeralPhoto, .ephemeralVideo: "timer"
        case .poll: "chart.bar.xaxis"
        case .call: "phone"
        case .payment: "creditcard"
        case .event, .notice: "info.circle"
        case .text, .other, .file: "paperclip"
        }
    }
}

extension ConversationSummaryRecord {
    /// The conversation's name as shown: the account's conversation with itself is Note to Self.
    var shownTitle: String {
        noteToSelf ? String(localized: "Note to Self") : title
    }
}
