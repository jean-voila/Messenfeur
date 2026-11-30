//! Conversions between model types and table rows.

use crate::{Result, StoreError};
use messenfeur_model::{
    Account, AccountId, AccountState, Attachment, CallOutcome, Conversation, ConversationKey, ConversationKind,
    ContentKind, EphemeralView, Message, MessageBody, MessageId, MessageState, PaymentKind, Preview, Sender, Story,
    StoryContent, TextStyle,
};
use rusqlite::Row;
use std::borrow::Cow;

/// A conversation as the inbox lists it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConversationSummary {
    pub conversation: Conversation,
    pub last_message: Option<LastMessage>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LastMessage {
    pub preview: Preview,
    pub sender: Sender,
    pub state: MessageState,
    pub sent_at_ms: i64,
}

pub(crate) const MESSAGE_SELECT: &str = "SELECT id, account_id, conversation_remote_id, remote_id, sender_remote_id, \
     sent_at_ms, body_kind, body_text, state, state_reason, reply_to_remote_id FROM messages";

fn corrupt(what: impl Into<String>) -> StoreError {
    StoreError::Corrupt(what.into())
}

fn account_id(text: &str) -> Result<AccountId> {
    AccountId::parse(text).ok_or_else(|| corrupt(format!("account id {text}")))
}

pub(crate) fn account_state_to_row(state: &AccountState) -> (&'static str, Option<&str>) {
    match state {
        AccountState::Active => ("active", None),
        AccountState::NeedsAttention { reason } => ("attention", Some(reason.as_str())),
        AccountState::SignedOut => ("signed_out", None),
    }
}

pub(crate) fn account_from_row(row: &Row<'_>) -> rusqlite::Result<Result<Account>> {
    let id: String = row.get(0)?;
    let display_name: String = row.get(1)?;
    let handle: Option<String> = row.get(2)?;
    let state: String = row.get(3)?;
    let reason: Option<String> = row.get(4)?;
    Ok((|| {
        let id = account_id(&id)?;
        let state = match state.as_str() {
            "active" => AccountState::Active,
            "attention" => AccountState::NeedsAttention { reason: reason.unwrap_or_default() },
            "signed_out" => AccountState::SignedOut,
            other => return Err(corrupt(format!("account state {other}"))),
        };
        Ok(Account { service: id.service(), id, display_name, handle, state })
    })())
}

pub(crate) fn kind_to_row(kind: ConversationKind) -> &'static str {
    match kind {
        ConversationKind::Direct => "direct",
        ConversationKind::Group => "group",
    }
}

fn kind_from_row(kind: &str) -> Result<ConversationKind> {
    match kind {
        "direct" => Ok(ConversationKind::Direct),
        "group" => Ok(ConversationKind::Group),
        other => Err(corrupt(format!("conversation kind {other}"))),
    }
}

pub(crate) fn conversation_from_row(row: &Row<'_>) -> rusqlite::Result<Result<Conversation>> {
    let account: String = row.get(0)?;
    let remote_id: String = row.get(1)?;
    let kind: String = row.get(2)?;
    let title: Option<String> = row.get(3)?;
    let last_activity_ms: i64 = row.get(4)?;
    let unread_count: u32 = row.get(5)?;
    let muted: bool = row.get(6)?;
    let pinned: bool = row.get(7)?;
    let archived: bool = row.get(8)?;
    let request: bool = row.get("request")?;
    Ok((|| {
        Ok(Conversation {
            key: ConversationKey::new(account_id(&account)?, remote_id),
            kind: kind_from_row(&kind)?,
            title,
            participants: Vec::new(),
            last_activity_ms,
            unread_count,
            muted,
            pinned,
            archived,
            request,
        })
    })())
}

pub(crate) fn summary_from_row(row: &Row<'_>) -> rusqlite::Result<Result<ConversationSummary>> {
    let conversation = conversation_from_row(row)?;
    let preview: Option<String> = row.get(9)?;
    let sender: Option<String> = row.get(10)?;
    let state: Option<String> = row.get(11)?;
    let reason: Option<String> = row.get(12)?;
    let sent_at_ms: Option<i64> = row.get(13)?;
    let preview_kind: Option<String> = row.get(14)?;
    Ok((|| {
        let last_message = match (preview, state, sent_at_ms) {
            (Some(text), Some(state), Some(sent_at_ms)) => Some(LastMessage {
                // Rows from before version 3 have no kind; their preview was plain text.
                preview: Preview {
                    kind: preview_kind.as_deref().and_then(ContentKind::from_code).unwrap_or(ContentKind::Text),
                    text,
                },
                sender: sender.map(Sender::Participant).unwrap_or(Sender::Me),
                state: MessageState::from_code(&state, reason).ok_or_else(|| corrupt(format!("state {state}")))?,
                sent_at_ms,
            }),
            _ => None,
        };
        Ok(ConversationSummary { conversation: conversation?, last_message })
    })())
}

pub(crate) fn body_to_row(body: &MessageBody) -> (&'static str, Option<Cow<'_, str>>) {
    match body {
        MessageBody::Text { text } => ("text", Some(Cow::Borrowed(text))),
        MessageBody::Media { caption, .. } => ("media", caption.as_deref().map(Cow::Borrowed)),
        // "photo" or "video", the view mode, and the openings on this device. Rows from
        // before view modes hold only the first part.
        MessageBody::Ephemeral { video, view, views, .. } => (
            "ephemeral",
            Some(Cow::Owned(format!("{}:{}:{views}", if *video { "video" } else { "photo" }, view.code()))),
        ),
        MessageBody::Notice { text } => ("notice", Some(Cow::Borrowed(text))),
        MessageBody::Poll { question, options, multiple, ended } => (
            "poll",
            Some(Cow::Owned(
                serde_json::json!({ "question": question, "options": options, "multiple": multiple, "ended": ended }).to_string(),
            )),
        ),
        // "audio" or "video", then the outcome.
        MessageBody::Call { video, outcome } => {
            ("call", Some(Cow::Owned(format!("{}:{}", if *video { "video" } else { "audio" }, outcome.code()))))
        }
        MessageBody::Payment { kind, note } => {
            ("payment", Some(Cow::Owned(serde_json::json!({ "kind": kind.code(), "note": note }).to_string())))
        }
        MessageBody::Unsupported { description } => ("unsupported", Some(Cow::Borrowed(description))),
    }
}

fn ephemeral_from_row(text: Option<&str>) -> MessageBody {
    let mut parts = text.unwrap_or_default().split(':');
    let video = parts.next() == Some("video");
    let view = EphemeralView::from_code(parts.next().unwrap_or_default());
    let views = parts.next().and_then(|count| count.parse().ok()).unwrap_or(0);
    // The media, if any, is read with the attachments.
    MessageBody::Ephemeral { video, view, media: None, views }
}

fn poll_from_row(text: Option<&str>) -> MessageBody {
    let value: serde_json::Value = text.and_then(|text| serde_json::from_str(text).ok()).unwrap_or_default();
    MessageBody::Poll {
        question: value["question"].as_str().unwrap_or_default().to_owned(),
        options: value["options"]
            .as_array()
            .map(|options| options.iter().filter_map(|option| option.as_str().map(str::to_owned)).collect())
            .unwrap_or_default(),
        multiple: value["multiple"].as_bool().unwrap_or(false),
        ended: value["ended"].as_bool().unwrap_or(false),
    }
}

pub(crate) fn state_to_row(state: &MessageState) -> (&'static str, Option<&str>) {
    match state {
        MessageState::Failed { reason } => (state.code(), Some(reason.as_str())),
        other => (other.code(), None),
    }
}

pub(crate) fn message_from_row(row: &Row<'_>) -> rusqlite::Result<Result<Message>> {
    let id: String = row.get(0)?;
    let account: String = row.get(1)?;
    let conversation: String = row.get(2)?;
    let remote_id: Option<String> = row.get(3)?;
    let sender: Option<String> = row.get(4)?;
    let sent_at_ms: i64 = row.get(5)?;
    let body_kind: String = row.get(6)?;
    let body_text: Option<String> = row.get(7)?;
    let state: String = row.get(8)?;
    let reason: Option<String> = row.get(9)?;
    let reply_to: Option<String> = row.get(10)?;
    Ok((|| {
        let body = match body_kind.as_str() {
            "text" => MessageBody::Text { text: body_text.unwrap_or_default() },
            "media" => MessageBody::Media { attachments: Vec::new(), caption: body_text },
            "ephemeral" => ephemeral_from_row(body_text.as_deref()),
            "notice" => MessageBody::Notice { text: body_text.unwrap_or_default() },
            "poll" => poll_from_row(body_text.as_deref()),
            "call" => {
                let text = body_text.unwrap_or_default();
                let (kind, outcome) = text.split_once(':').unwrap_or((text.as_str(), ""));
                MessageBody::Call { video: kind == "video", outcome: CallOutcome::from_code(outcome) }
            }
            "payment" => {
                let value: serde_json::Value = body_text.as_deref().and_then(|text| serde_json::from_str(text).ok()).unwrap_or_default();
                MessageBody::Payment {
                    kind: PaymentKind::from_code(value["kind"].as_str().unwrap_or_default()),
                    note: value["note"].as_str().map(str::to_owned),
                }
            }
            "unsupported" => MessageBody::Unsupported { description: body_text.unwrap_or_default() },
            other => return Err(corrupt(format!("body kind {other}"))),
        };
        Ok(Message {
            id: MessageId(id),
            conversation: ConversationKey::new(account_id(&account)?, conversation),
            remote_id,
            sender: sender.map(Sender::Participant).unwrap_or(Sender::Me),
            sent_at_ms,
            body,
            state: MessageState::from_code(&state, reason).ok_or_else(|| corrupt(format!("state {state}")))?,
            reply_to,
            // Read separately.
            reactions: Vec::new(),
        })
    })())
}

/// The account's own reactions are stored with an empty sender.
pub(crate) fn reaction_sender_to_row(sender: &Sender) -> &str {
    match sender {
        Sender::Me => "",
        Sender::Participant(id) => id.as_str(),
    }
}

pub(crate) fn reaction_from_row(row: &Row<'_>) -> rusqlite::Result<messenfeur_model::Reaction> {
    let sender: String = row.get(0)?;
    Ok(messenfeur_model::Reaction {
        sender: if sender.is_empty() { Sender::Me } else { Sender::Participant(sender) },
        emoji: row.get(1)?,
    })
}

pub(crate) fn attachment_from_row(row: &Row<'_>) -> rusqlite::Result<Attachment> {
    let mime_type: String = row.get(0)?;
    let kind: Option<String> = row.get(9)?;
    Ok(Attachment {
        kind: kind
            .as_deref()
            .and_then(ContentKind::from_code)
            .unwrap_or_else(|| ContentKind::for_mime_type(&mime_type)),
        mime_type,
        file_name: row.get(1)?,
        size_bytes: row.get::<_, Option<i64>>(2)?.map(|size| size as u64),
        width: row.get(3)?,
        height: row.get(4)?,
        duration_ms: row.get::<_, Option<i64>>(5)?.map(|duration| duration as u64),
        local_uri: row.get(6)?,
        remote_ref: row.get(7)?,
        preview_ref: row.get(8)?,
    })
}

fn attachment_to_json(attachment: &Attachment) -> serde_json::Value {
    serde_json::json!({
        "kind": attachment.kind.code(),
        "mime_type": attachment.mime_type,
        "file_name": attachment.file_name,
        "size_bytes": attachment.size_bytes,
        "width": attachment.width,
        "height": attachment.height,
        "duration_ms": attachment.duration_ms,
        "local_uri": attachment.local_uri,
        "remote_ref": attachment.remote_ref,
        "preview_ref": attachment.preview_ref,
    })
}

fn attachment_from_json(value: &serde_json::Value) -> Attachment {
    let text = |key: &str| value[key].as_str().map(str::to_owned);
    let mime_type = text("mime_type").unwrap_or_default();
    Attachment {
        kind: value["kind"].as_str().and_then(ContentKind::from_code).unwrap_or_else(|| ContentKind::for_mime_type(&mime_type)),
        mime_type,
        file_name: text("file_name"),
        size_bytes: value["size_bytes"].as_u64(),
        width: value["width"].as_u64().map(|width| width as u32),
        height: value["height"].as_u64().map(|height| height as u32),
        duration_ms: value["duration_ms"].as_u64(),
        local_uri: text("local_uri"),
        remote_ref: text("remote_ref"),
        preview_ref: text("preview_ref"),
    }
}

pub(crate) fn story_content_to_row(content: &StoryContent) -> String {
    match content {
        StoryContent::Media(attachment) => serde_json::json!({ "media": attachment_to_json(attachment) }),
        StoryContent::Text { text, foreground, background, angle, style } => serde_json::json!({
            "text": { "text": text, "foreground": foreground, "background": background, "angle": angle, "style": style.code() }
        }),
    }
    .to_string()
}

pub(crate) fn story_from_row(row: &Row<'_>) -> rusqlite::Result<Result<Story>> {
    let account: String = row.get(0)?;
    let remote_id: String = row.get(1)?;
    let author: String = row.get(2)?;
    let sent_at_ms: i64 = row.get(3)?;
    let group: Option<String> = row.get(4)?;
    let content: String = row.get(5)?;
    let allows_replies: bool = row.get(6)?;
    let viewed: bool = row.get(7)?;
    Ok((|| {
        let value: serde_json::Value = serde_json::from_str(&content).map_err(|_| corrupt("story content"))?;
        let content = if let Some(media) = value.get("media") {
            StoryContent::Media(attachment_from_json(media))
        } else if let Some(text) = value.get("text") {
            StoryContent::Text {
                text: text["text"].as_str().unwrap_or_default().to_owned(),
                foreground: text["foreground"].as_u64().map(|color| color as u32),
                background: text["background"]
                    .as_array()
                    .map(|colors| colors.iter().filter_map(|color| color.as_u64().map(|color| color as u32)).collect())
                    .unwrap_or_default(),
                angle: text["angle"].as_u64().unwrap_or_default() as u32,
                style: TextStyle::from_code(text["style"].as_str().unwrap_or_default()),
            }
        } else {
            return Err(corrupt("story content"));
        };
        Ok(Story {
            account: account_id(&account)?,
            remote_id,
            author: if author.is_empty() { Sender::Me } else { Sender::Participant(author) },
            sent_at_ms,
            group,
            content,
            allows_replies,
            viewed,
        })
    })())
}
