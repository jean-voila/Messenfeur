use crate::Service;

/// What a service allows. The interface reads this instead of testing the service, so the
/// same screen works for every service and offers only what will actually work.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Capabilities {
    /// Messages are end-to-end encrypted between participants.
    pub end_to_end_encrypted: bool,
    pub reactions: bool,
    pub replies: bool,
    pub edit: bool,
    /// Removing a sent message for everyone.
    pub unsend: bool,
    pub read_receipts: bool,
    pub typing_indicators: bool,
    pub media: bool,
    pub voice_messages: bool,
    pub disappearing_messages: bool,
    /// Longest text the service accepts in one message, if it states one.
    pub max_text_length: Option<u32>,
}

impl Capabilities {
    pub(crate) fn of(service: Service) -> Capabilities {
        match service {
            Service::Instagram => Capabilities {
                end_to_end_encrypted: false,
                reactions: true,
                replies: true,
                edit: true,
                unsend: true,
                read_receipts: true,
                typing_indicators: true,
                media: true,
                voice_messages: true,
                disappearing_messages: true,
                max_text_length: None,
            },
            Service::Messenger => Capabilities {
                end_to_end_encrypted: false,
                reactions: true,
                replies: true,
                edit: true,
                unsend: true,
                read_receipts: true,
                typing_indicators: true,
                media: true,
                voice_messages: true,
                disappearing_messages: false,
                max_text_length: None,
            },
            Service::Signal => Capabilities {
                end_to_end_encrypted: true,
                reactions: true,
                replies: true,
                edit: true,
                unsend: true,
                read_receipts: true,
                typing_indicators: true,
                media: true,
                voice_messages: true,
                disappearing_messages: true,
                max_text_length: None,
            },
            Service::Telegram => Capabilities {
                end_to_end_encrypted: false,
                reactions: true,
                replies: true,
                edit: true,
                unsend: true,
                read_receipts: true,
                typing_indicators: true,
                media: true,
                voice_messages: true,
                disappearing_messages: false,
                max_text_length: Some(4096),
            },
            Service::WhatsApp => Capabilities {
                end_to_end_encrypted: true,
                reactions: true,
                replies: true,
                edit: true,
                unsend: true,
                read_receipts: true,
                typing_indicators: true,
                media: true,
                voice_messages: true,
                disappearing_messages: true,
                max_text_length: Some(65536),
            },
            Service::Sms => Capabilities {
                end_to_end_encrypted: false,
                reactions: false,
                replies: false,
                edit: false,
                unsend: false,
                read_receipts: false,
                typing_indicators: false,
                media: true,
                voice_messages: false,
                disappearing_messages: false,
                max_text_length: None,
            },
        }
    }
}
