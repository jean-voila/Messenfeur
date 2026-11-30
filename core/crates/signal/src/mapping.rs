//! Translation of decrypted Signal contents into Messenfeur's model.
//!
//! Everything here is pure: it takes the protocol messages presage decrypted and returns
//! [`Update`]s, so it is tested offline with messages built in the tests.

use crate::ids::{GroupId, MessageKey, aci_string, attachment_ref, group_id_of, thread_remote_id};
use messenfeur_model::{
    AccountId, Attachment, CallOutcome, ContentKind, ConversationKey, EphemeralView, Message, MessageBody, MessageId,
    MessageState, PaymentKind, Sender, Story, StoryContent, TextStyle,
};
use presage::libsignal_service::content::{Content, ContentBody};
use presage::libsignal_service::proto::{
    AttachmentPointer, CallMessage, DataMessage, EditMessage, ReceiptMessage, StoryMessage, SyncMessage, TextAttachment,
    TypingMessage, attachment_pointer, data_message, receipt_message, story_message, sync_message, text_attachment,
    typing_message,
};
use presage::libsignal_service::protocol::ServiceId;

/// Something that changed in the account, in the model's terms.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Update {
    /// A new message, sent by someone else or by one of the account's devices.
    Message {
        message: Message,
        /// The group the message belongs to, so its title and members can be read.
        group: Option<GroupId>,
        /// Seconds after which the message disappears, counted from when it is read.
        expires_in_secs: u32,
    },
    /// A reaction set, or removed with `None`.
    Reaction { conversation: ConversationKey, target: String, sender: Sender, emoji: Option<String> },
    /// A message deleted for everyone by its author.
    Deleted { conversation: ConversationKey, target: String },
    /// New text for a message, from its author.
    Edited { conversation: ConversationKey, target: String, text: String },
    /// A recipient received, read or viewed the account's messages (remote ids).
    Receipt { from: String, read: bool, targets: Vec<String> },
    /// Another device of the account read these messages (remote ids).
    ReadElsewhere { targets: Vec<String> },
    /// Someone started or stopped typing.
    Typing { conversation: ConversationKey, participant: String, started: bool },
    /// The disappearing-message timer of the conversation changed.
    ExpirationTimer { conversation: ConversationKey, seconds: u32 },
    /// The group changed (title, members, avatar): its description must be read again.
    GroupChanged { conversation: ConversationKey, group: GroupId },
    /// Someone voted on a poll (an empty list takes the vote back).
    PollVote { conversation: ConversationKey, target: String, voter: Sender, options: Vec<u32>, vote_count: u32 },
    /// The poll's author closed it.
    PollEnded { conversation: ConversationKey, target: String },
    /// A story shared with the account, or one of its own from another device.
    Story(Story),
    /// Another device of the account viewed these stories or view-once messages (remote ids).
    ViewedElsewhere { targets: Vec<String> },
    /// Call signaling for a one-to-one call, to hand to the calling engine at once.
    CallSignal(CallSignal),
    /// Another device of the account took part in a call, or it ended there.
    CallEvent { conversation: ConversationKey, call_id: u64, at_ms: i64, video: bool, incoming: bool, outcome: Option<CallOutcome> },
    /// Another device of the account answered a message request.
    RequestAnswered { conversation: ConversationKey, answer: RequestAnswer },
}

/// What the account did with a message request.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RequestAnswer {
    Accept,
    Delete,
    Block,
    /// Blocked and deleted, or reported as spam.
    BlockAndDelete,
}

/// One call message from a person's device.
#[derive(Debug, Clone, PartialEq)]
pub struct CallSignal {
    /// The caller's (or callee's) ACI.
    pub peer: String,
    pub device: u32,
    /// When the server received it, to tell stale offers apart.
    pub server_ms: i64,
    pub message: CallMessage,
}

impl Eq for CallSignal {}

/// The account a content was received by.
#[derive(Debug, Clone)]
pub struct Local {
    pub account: AccountId,
    /// The account's own ACI, as a lowercase UUID.
    pub aci: String,
}

impl Local {
    fn sender(&self, author: &str) -> Sender {
        if author == self.aci { Sender::Me } else { Sender::Participant(author.to_owned()) }
    }

    fn key(&self, remote_id: String) -> ConversationKey {
        ConversationKey::new(self.account.clone(), remote_id)
    }
}

/// The updates carried by one decrypted content.
pub fn updates_from_content(local: &Local, content: &Content) -> Vec<Update> {
    let author = aci_string(&content.metadata.sender);
    let Some(author) = author else { return Vec::new() };
    match &content.body {
        ContentBody::DataMessage(data) => {
            let thread = match &data.group_v2 {
                Some(group) => group.master_key.as_deref().and_then(group_id_of).map(Thread::Group),
                None => Some(Thread::Contact(author.clone())),
            };
            let Some(thread) = thread else { return Vec::new() };
            let timestamp = data.timestamp.unwrap_or_else(|| content.metadata.client_timestamp.timestamp_millis() as u64);
            from_data_message(local, &thread, &author, timestamp, data)
        }
        ContentBody::EditMessage(edit) => {
            let thread = edit_thread(edit, &author);
            thread.map(|thread| from_edit(local, &thread, &author, edit)).unwrap_or_default()
        }
        ContentBody::SynchronizeMessage(sync) if author == local.aci => from_sync(local, sync),
        ContentBody::ReceiptMessage(receipt) => from_receipt(local, &author, receipt),
        ContentBody::TypingMessage(typing) => from_typing(local, &author, typing),
        ContentBody::StoryMessage(story) => {
            let timestamp = content.metadata.client_timestamp.timestamp_millis() as u64;
            story_of(local, &author, timestamp, story).map(Update::Story).into_iter().collect()
        }
        ContentBody::CallMessage(call) if author != local.aci => vec![Update::CallSignal(CallSignal {
            peer: author,
            device: u32::from(content.metadata.sender_device),
            server_ms: content.metadata.server_timestamp.timestamp_millis(),
            message: call.clone(),
        })],
        _ => Vec::new(),
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum Thread {
    /// The other person's ACI, or the account's own for notes to self.
    Contact(String),
    Group(GroupId),
}

impl Thread {
    fn remote_id(&self) -> String {
        match self {
            Thread::Contact(aci) => aci.clone(),
            Thread::Group(group) => thread_remote_id(Some(group), ""),
        }
    }

    fn group(&self) -> Option<GroupId> {
        match self {
            Thread::Group(group) => Some(*group),
            Thread::Contact(_) => None,
        }
    }
}

fn edit_thread(edit: &EditMessage, author: &str) -> Option<Thread> {
    match edit.data_message.as_ref().and_then(|data| data.group_v2.as_ref()) {
        Some(group) => group.master_key.as_deref().and_then(group_id_of).map(Thread::Group),
        None => Some(Thread::Contact(author.to_owned())),
    }
}

fn from_data_message(local: &Local, thread: &Thread, author: &str, timestamp: u64, data: &DataMessage) -> Vec<Update> {
    let conversation = local.key(thread.remote_id());
    let mut updates = Vec::new();
    let flags = data.flags.unwrap_or_default();

    let story_reply = data.story_context.as_ref().and_then(story_reply_target);
    if let Some(reaction) = &data.reaction {
        // A reaction to a story reads as a message answering it, as in Signal.
        if let (Some(story), Some(emoji)) = (&story_reply, reaction.emoji.clone().filter(|emoji| !emoji.is_empty())) {
            if !reaction.remove() {
                let remote_id = MessageKey::new(author.to_owned(), timestamp).remote_id();
                updates.push(Update::Message {
                    message: Message {
                        id: MessageId(format!("signal:{remote_id}")),
                        conversation,
                        remote_id: Some(remote_id),
                        sender: local.sender(author),
                        sent_at_ms: timestamp as i64,
                        body: MessageBody::Text { text: emoji },
                        state: if author == local.aci { MessageState::Sent } else { MessageState::Received },
                        reply_to: Some(story.clone()),
                        reactions: Vec::new(),
                    },
                    group: thread.group(),
                    expires_in_secs: data.expire_timer.unwrap_or_default(),
                });
            }
            return updates;
        }
        if data.story_context.is_none() {
            if let (Some(target_author), Some(target_ts)) = (reaction_author(reaction), reaction.target_sent_timestamp) {
                updates.push(Update::Reaction {
                    conversation: conversation.clone(),
                    target: MessageKey::new(target_author, target_ts).remote_id(),
                    sender: local.sender(author),
                    emoji: if reaction.remove() { None } else { reaction.emoji.clone().filter(|emoji| !emoji.is_empty()) },
                });
            }
        }
        return updates;
    }
    if let Some(delete) = &data.delete {
        if let Some(target) = delete.target_sent_timestamp {
            updates.push(Update::Deleted { conversation, target: MessageKey::new(author.to_owned(), target).remote_id() });
        }
        return updates;
    }
    if let Some(vote) = &data.poll_vote {
        let target_author = vote.target_author_aci_binary.as_deref().and_then(uuid_from_bytes);
        if let (Some(target_author), Some(target_ts)) = (target_author, vote.target_sent_timestamp) {
            updates.push(Update::PollVote {
                conversation,
                target: MessageKey::new(target_author, target_ts).remote_id(),
                voter: local.sender(author),
                options: vote.option_indexes.clone(),
                vote_count: vote.vote_count.unwrap_or_default(),
            });
        }
        return updates;
    }
    if let Some(end) = &data.poll_terminate {
        if let Some(target) = end.target_sent_timestamp {
            updates.push(Update::PollEnded { conversation, target: MessageKey::new(author.to_owned(), target).remote_id() });
        }
        return updates;
    }
    if flags & data_message::Flags::ExpirationTimerUpdate as u32 != 0 {
        updates.push(Update::ExpirationTimer { conversation, seconds: data.expire_timer.unwrap_or_default() });
        return updates;
    }
    if let Some(group) = thread.group() {
        if data.group_v2.as_ref().is_some_and(|context| context.group_change.is_some()) {
            updates.push(Update::GroupChanged { conversation: conversation.clone(), group });
        }
    }
    let Some(body) = body_of(data) else { return updates };
    let remote_id = MessageKey::new(author.to_owned(), timestamp).remote_id();
    let message = Message {
        id: MessageId(format!("signal:{remote_id}")),
        conversation,
        remote_id: Some(remote_id),
        sender: local.sender(author),
        sent_at_ms: timestamp as i64,
        body,
        state: if author == local.aci { MessageState::Sent } else { MessageState::Received },
        reply_to: story_reply.or_else(|| data.quote.as_ref().and_then(quote_target)),
        reactions: Vec::new(),
    };
    updates.push(Update::Message { message, group: thread.group(), expires_in_secs: data.expire_timer.unwrap_or_default() });
    updates
}

fn from_edit(local: &Local, thread: &Thread, author: &str, edit: &EditMessage) -> Vec<Update> {
    let (Some(target), Some(data)) = (edit.target_sent_timestamp, edit.data_message.as_ref()) else { return Vec::new() };
    let Some(text) = data.body.clone() else { return Vec::new() };
    vec![Update::Edited {
        conversation: local.key(thread.remote_id()),
        target: MessageKey::new(author.to_owned(), target).remote_id(),
        text,
    }]
}

fn from_sync(local: &Local, sync: &SyncMessage) -> Vec<Update> {
    let mut updates = Vec::new();
    if let Some(sync_message::Content::Sent(sent)) = &sync.content {
        let thread = match sent.message.as_ref().or(sent.edit_message.as_ref().and_then(|edit| edit.data_message.as_ref())) {
            Some(data) if data.group_v2.is_some() => {
                data.group_v2.as_ref().and_then(|group| group.master_key.as_deref()).and_then(group_id_of).map(Thread::Group)
            }
            _ => sent.parse_destination_service_id().as_ref().and_then(aci_string).map(Thread::Contact),
        };
        if let Some(story) = &sent.story_message {
            let timestamp = sent.timestamp.unwrap_or_default();
            if let Some(story) = story_of(local, &local.aci, timestamp, story) {
                updates.push(Update::Story(story));
            }
        }
        if let Some(thread) = thread.filter(|_| sent.story_message.is_none()) {
            if let Some(data) = &sent.message {
                let timestamp = sent.timestamp.or(data.timestamp).unwrap_or_default();
                updates.extend(from_data_message(local, &thread, &local.aci, timestamp, data));
            }
            if let Some(edit) = &sent.edit_message {
                updates.extend(from_edit(local, &thread, &local.aci, edit));
            }
        }
    }
    match &sync.content {
        Some(sync_message::Content::CallEvent(event)) => updates.extend(call_event(local, event)),
        Some(sync_message::Content::MessageRequestResponse(response)) => {
            let thread = match (&response.group_id, response.thread_aci_binary.as_deref().and_then(uuid_from_bytes)) {
                (Some(group), _) if group.len() == 32 => {
                    let mut id = [0u8; 32];
                    id.copy_from_slice(group);
                    Some(thread_remote_id(Some(&GroupId(id)), ""))
                }
                (_, Some(aci)) => Some(aci),
                _ => response.thread_aci.as_deref().and_then(normalize_aci),
            };
            use sync_message::message_request_response::Type;
            let answer = match response.r#type() {
                Type::Accept => Some(RequestAnswer::Accept),
                Type::Delete => Some(RequestAnswer::Delete),
                Type::Block => Some(RequestAnswer::Block),
                Type::BlockAndDelete | Type::Spam | Type::BlockAndSpam => Some(RequestAnswer::BlockAndDelete),
                Type::Unknown => None,
            };
            if let (Some(thread), Some(answer)) = (thread, answer) {
                updates.push(Update::RequestAnswered { conversation: local.key(thread), answer });
            }
        }
        _ => {}
    }
    let viewed: Vec<String> = sync
        .viewed
        .iter()
        .filter_map(|viewed| {
            let author = viewed
                .sender_aci_binary
                .as_deref()
                .and_then(uuid_from_bytes)
                .or_else(|| viewed.sender_aci.as_deref().and_then(normalize_aci))?;
            Some(MessageKey::new(author, viewed.timestamp?).remote_id())
        })
        .collect();
    if !viewed.is_empty() {
        updates.push(Update::ViewedElsewhere { targets: viewed });
    }
    let read: Vec<String> = sync
        .read
        .iter()
        .filter_map(|read| {
            let author = read
                .sender_aci_binary
                .as_deref()
                .and_then(uuid_from_bytes)
                .or_else(|| read.sender_aci.as_deref().and_then(normalize_aci))?;
            Some(MessageKey::new(author, read.timestamp?).remote_id())
        })
        .collect();
    if !read.is_empty() {
        updates.push(Update::ReadElsewhere { targets: read });
    }
    updates
}

fn from_receipt(local: &Local, author: &str, receipt: &ReceiptMessage) -> Vec<Update> {
    if receipt.timestamp.is_empty() || author == local.aci {
        return Vec::new();
    }
    let read = matches!(receipt.r#type(), receipt_message::Type::Read | receipt_message::Type::Viewed);
    let targets = receipt.timestamp.iter().map(|timestamp| MessageKey::new(local.aci.clone(), *timestamp).remote_id()).collect();
    vec![Update::Receipt { from: author.to_owned(), read, targets }]
}

fn from_typing(local: &Local, author: &str, typing: &TypingMessage) -> Vec<Update> {
    if author == local.aci {
        return Vec::new();
    }
    let remote_id = match &typing.group_id {
        Some(id) if id.len() == 32 => {
            let mut group = [0u8; 32];
            group.copy_from_slice(id);
            thread_remote_id(Some(&GroupId(group)), "")
        }
        Some(_) => return Vec::new(),
        None => author.to_owned(),
    };
    vec![Update::Typing {
        conversation: local.key(remote_id),
        participant: author.to_owned(),
        started: typing.action() == typing_message::Action::Started,
    }]
}

fn reaction_author(reaction: &data_message::Reaction) -> Option<String> {
    reaction
        .target_author_aci_binary
        .as_deref()
        .and_then(uuid_from_bytes)
        .or_else(|| reaction.target_author_aci.as_deref().and_then(normalize_aci))
}

fn quote_target(quote: &data_message::Quote) -> Option<String> {
    let author = quote
        .author_aci_binary
        .as_deref()
        .and_then(uuid_from_bytes)
        .or_else(|| quote.author_aci.as_deref().and_then(normalize_aci))?;
    Some(MessageKey::new(author, quote.id?).remote_id())
}

fn uuid_from_bytes(bytes: &[u8]) -> Option<String> {
    presage::libsignal_service::prelude::Uuid::from_slice(bytes).ok().map(|uuid| uuid.to_string())
}

fn normalize_aci(text: &str) -> Option<String> {
    ServiceId::parse_from_service_id_string(text).as_ref().and_then(aci_string)
}

/// What a data message shows, or `None` when it carries nothing to display.
fn body_of(data: &DataMessage) -> Option<MessageBody> {
    let text = data.body.clone().filter(|body| !body.is_empty());
    if let Some(sticker) = &data.sticker {
        let attachment = sticker.data.as_ref().map(|pointer| {
            let mut attachment = attachment_of(pointer);
            attachment.kind = ContentKind::Sticker;
            attachment
        });
        return Some(MessageBody::Media { attachments: attachment.into_iter().collect(), caption: sticker.emoji.clone() });
    }
    if data.is_view_once() {
        let media = data.attachments.first().map(attachment_of);
        let video = media.as_ref().is_some_and(|media| media.kind == ContentKind::Video);
        return Some(MessageBody::Ephemeral { video, view: EphemeralView::Once, media, views: 0 });
    }
    let mut attachments: Vec<Attachment> = data.attachments.iter().map(attachment_of).collect();
    if attachments.is_empty() {
        if let Some(preview) = data.preview.first() {
            if let Some(url) = preview.url.clone() {
                attachments.push(Attachment {
                    kind: ContentKind::Link,
                    mime_type: "text/html".into(),
                    file_name: preview.title.clone().filter(|title| !title.is_empty()),
                    size_bytes: None,
                    width: preview.image.as_ref().and_then(|image| image.width),
                    height: preview.image.as_ref().and_then(|image| image.height),
                    duration_ms: None,
                    local_uri: None,
                    remote_ref: Some(url),
                    preview_ref: preview.image.as_ref().map(attachment_ref),
                });
            }
        }
    }
    if !attachments.is_empty() {
        return Some(MessageBody::Media { attachments, caption: text });
    }
    if let Some(text) = text {
        return Some(MessageBody::Text { text });
    }
    if let Some(poll) = &data.poll_create {
        return Some(MessageBody::Poll {
            question: poll.question.clone().unwrap_or_default(),
            options: poll.options.clone(),
            multiple: poll.allow_multiple(),
            ended: false,
        });
    }
    if let Some(payment) = &data.payment {
        use data_message::payment::{Item, activation};
        return Some(match &payment.item {
            Some(Item::Notification(notification)) => {
                MessageBody::Payment { kind: PaymentKind::Payment, note: notification.note.clone().filter(|note| !note.is_empty()) }
            }
            Some(Item::Activation(activation)) if activation.r#type() == activation::Type::Activated => {
                MessageBody::Payment { kind: PaymentKind::Activated, note: None }
            }
            Some(Item::Activation(_)) => MessageBody::Payment { kind: PaymentKind::ActivationRequest, note: None },
            None => MessageBody::Unsupported { description: String::new() },
        });
    }
    if data.gift_badge.is_some() || !data.contact.is_empty() {
        return Some(MessageBody::Unsupported { description: String::new() });
    }
    None
}

/// The remote id a reply or reaction to a story points at: `story:` and the story's key.
fn story_reply_target(context: &data_message::StoryContext) -> Option<String> {
    let author = context
        .author_aci_binary
        .as_deref()
        .and_then(uuid_from_bytes)
        .or_else(|| context.author_aci.as_deref().and_then(normalize_aci))?;
    Some(format!("{STORY_PREFIX}{}", MessageKey::new(author, context.sent_timestamp?).remote_id()))
}

/// Replies to a story point at `story:author:timestamp`.
pub const STORY_PREFIX: &str = "story:";

/// A story as the model keeps it.
pub fn story_of(local: &Local, author: &str, timestamp: u64, story: &StoryMessage) -> Option<Story> {
    let content = match story.attachment.as_ref()? {
        story_message::Attachment::FileAttachment(pointer) => StoryContent::Media(attachment_of(pointer)),
        story_message::Attachment::TextAttachment(text) => text_story(text),
    };
    let group = story.group.as_ref().and_then(|group| group.master_key.as_deref()).and_then(group_id_of);
    Some(Story {
        account: local.account.clone(),
        remote_id: MessageKey::new(author.to_owned(), timestamp).remote_id(),
        author: local.sender(author),
        sent_at_ms: timestamp as i64,
        group: group.map(|group| thread_remote_id(Some(&group), "")),
        content,
        allows_replies: story.allows_replies(),
        viewed: author == local.aci,
    })
}

fn text_story(text: &TextAttachment) -> StoryContent {
    let (background, angle) = match &text.background {
        Some(text_attachment::Background::Color(color)) => (vec![*color], 0),
        Some(text_attachment::Background::Gradient(gradient)) => {
            let colors = if gradient.colors.is_empty() {
                [gradient.start_color, gradient.end_color].into_iter().flatten().collect()
            } else {
                gradient.colors.clone()
            };
            (colors, gradient.angle.unwrap_or_default())
        }
        None => (Vec::new(), 0),
    };
    use text_attachment::Style;
    let style = match text.text_style() {
        Style::Bold => TextStyle::Bold,
        Style::Serif => TextStyle::Serif,
        Style::Script => TextStyle::Script,
        Style::Condensed => TextStyle::Condensed,
        Style::Default | Style::Regular => TextStyle::Regular,
    };
    StoryContent::Text {
        text: text.text.clone().unwrap_or_default(),
        foreground: text.text_foreground_color,
        background,
        angle,
        style,
    }
}

/// A call another device of the account took part in.
fn call_event(local: &Local, event: &sync_message::CallEvent) -> Option<Update> {
    use sync_message::call_event::{Direction, Event, Type};
    let peer = event.conversation_id.as_deref().and_then(uuid_from_bytes)?;
    let video = match event.r#type() {
        Type::AudioCall => false,
        Type::VideoCall => true,
        // Group and link calls are not shown here.
        _ => return None,
    };
    let incoming = event.direction() == Direction::Incoming;
    let outcome = match event.event() {
        Event::Accepted => Some(CallOutcome::Answered),
        Event::NotAccepted => Some(if incoming { CallOutcome::Declined } else { CallOutcome::Missed }),
        Event::Delete => None,
        _ => Some(CallOutcome::Missed),
    };
    Some(Update::CallEvent {
        conversation: local.key(peer),
        call_id: event.call_id?,
        at_ms: event.timestamp.unwrap_or_default() as i64,
        video,
        incoming,
        outcome,
    })
}

/// An attachment as the service describes it. Its bytes are fetched on demand with the
/// reference, which holds the pointer and its key.
pub fn attachment_of(pointer: &AttachmentPointer) -> Attachment {
    let mime_type = pointer.content_type.clone().unwrap_or_else(|| "application/octet-stream".into());
    let flags = pointer.flags.unwrap_or_default();
    let kind = if flags & attachment_pointer::Flags::VoiceMessage as u32 != 0 {
        ContentKind::Voice
    } else if flags & attachment_pointer::Flags::Gif as u32 != 0 {
        ContentKind::Gif
    } else {
        ContentKind::for_mime_type(&mime_type)
    };
    Attachment {
        kind,
        mime_type,
        file_name: pointer.file_name.clone().filter(|name| !name.is_empty()),
        size_bytes: pointer.size.map(u64::from),
        width: pointer.width.filter(|width| *width > 0),
        height: pointer.height.filter(|height| *height > 0),
        duration_ms: None,
        local_uri: None,
        remote_ref: Some(attachment_ref(pointer)),
        preview_ref: None,
    }
}

#[cfg(test)]
mod tests;
