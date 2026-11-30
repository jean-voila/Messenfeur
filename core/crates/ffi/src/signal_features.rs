//! Signal beyond messages: polls, message requests, finding people, groups, stories, calls and
//! the message history of a newly linked device.

use crate::signal::signal_error;
use crate::{
    AttachmentRecord, ContactRecord, ConversationRef, CoreChange, CoreError, CoreResult, MessageRecord, MessenfeurCore,
    now_ms,
};
use messenfeur_model::{
    AccountId, CallOutcome, Conversation, ConversationKey, ConversationKind, Message, MessageBody, MessageId, MessageState,
    Participant, Sender, Service, Story, StoryContent,
};
use messenfeur_signal::{
    CallSignal, GroupChange, MessageKey, OutgoingAttachment, OutgoingStory, Person, RequestAnswer, STORY_PREFIX,
    group_of_remote_id,
};
use messenfeur_signal::proto::{CallMessage, call_message};

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct StoryRecord {
    pub account_id: String,
    pub remote_id: String,
    /// `None` for the account's own stories.
    pub author_remote_id: Option<String>,
    pub sent_at_ms: i64,
    /// The group it was shared in.
    pub group: Option<ConversationRef>,
    pub content: StoryContentRecord,
    pub allows_replies: bool,
    pub viewed: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum StoryContentRecord {
    Media { attachment: AttachmentRecord },
    /// Colors are 0xAARRGGBB. Two background colors or more make a gradient at `angle`
    /// degrees (0 runs from bottom to top). `style`: regular, bold, serif, script, condensed.
    Text { text: String, foreground: Option<u32>, background: Vec<u32>, angle: u32, style: String },
}

impl From<Story> for StoryRecord {
    fn from(story: Story) -> Self {
        StoryRecord {
            account_id: story.account.to_string(),
            group: story.group.map(|group| (&ConversationKey::new(story.account.clone(), group)).into()),
            remote_id: story.remote_id,
            author_remote_id: match story.author {
                Sender::Me => None,
                Sender::Participant(id) => Some(id),
            },
            sent_at_ms: story.sent_at_ms,
            content: match story.content {
                StoryContent::Media(attachment) => StoryContentRecord::Media { attachment: attachment.into() },
                StoryContent::Text { text, foreground, background, angle, style } => {
                    StoryContentRecord::Text { text, foreground, background, angle, style: style.code().into() }
                }
            },
            allows_replies: story.allows_replies,
            viewed: story.viewed,
        }
    }
}

/// A story to post.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum OutgoingStoryRecord {
    Text { text: String, background: u32, foreground: u32 },
    Media { mime_type: String, data: Vec<u8>, width: Option<u32>, height: Option<u32> },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct GroupMemberRecord {
    pub id: String,
    pub name: Option<String>,
    pub phone_number: Option<String>,
    pub avatar_url: Option<String>,
    pub admin: bool,
    /// Invited, not joined yet.
    pub pending: bool,
    /// The account itself.
    pub me: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct GroupDetailsRecord {
    pub title: String,
    pub description: Option<String>,
    pub members: Vec<GroupMemberRecord>,
    pub own_admin: bool,
    pub invited: bool,
    pub can_edit: bool,
    pub can_add: bool,
}

/// A change to a Signal group.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum GroupChangeRecord {
    Title { title: String },
    Description { text: String },
    /// `None` removes the picture.
    Avatar { image: Option<Vec<u8>> },
    Add { people: Vec<String> },
    Remove { person: String },
    Admin { person: String, admin: bool },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct TurnRelayRecord {
    pub urls: Vec<String>,
    pub username: String,
    pub password: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CallIdentitiesRecord {
    /// The account's identity public key, serialized.
    pub own: Vec<u8>,
    /// The person's, once known.
    pub peer: Option<Vec<u8>>,
    /// This device's id in the account.
    pub local_device: u32,
}

/// One call message, both ways. `opaque` and `candidates` are the calling engine's own data.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum CallSignalKind {
    Offer { video: bool, opaque: Vec<u8> },
    Answer { opaque: Vec<u8> },
    Ice { candidates: Vec<Vec<u8>> },
    /// `kind`: 0 normal, 1 accepted, 2 declined, 3 busy, 4 need permission. `device` names the
    /// device that accepted, declined or was busy.
    Hangup { kind: u32, device: Option<u32> },
    Busy,
    Opaque { data: Vec<u8>, urgent: bool },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CallSignalRecord {
    pub account_id: String,
    pub peer: String,
    pub device: u32,
    pub call_id: u64,
    pub kind: CallSignalKind,
    /// When Signal's server received it, and when it arrived here, for the message's age.
    pub server_ms: i64,
    pub received_ms: i64,
}

/// Where the transfer of the message history of a newly linked device stands.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum HistoryStateRecord {
    Waiting,
    Downloading,
    Importing { messages: u32 },
    Done { messages: u32 },
    Skipped,
    Failed { detail: String },
}

/// The call messages carried by one Signal call message, one per kind.
pub(crate) fn call_records(account: &AccountId, signal: CallSignal) -> Vec<CallSignalRecord> {
    let received_ms = now_ms();
    let record = |call_id: u64, kind: CallSignalKind| CallSignalRecord {
        account_id: account.to_string(),
        peer: signal.peer.clone(),
        device: signal.device,
        call_id,
        kind,
        server_ms: signal.server_ms,
        received_ms,
    };
    let message = &signal.message;
    let mut records = Vec::new();
    if let Some(offer) = &message.offer {
        let video = offer.r#type() == call_message::offer::Type::OfferVideoCall;
        records.push(record(offer.id.unwrap_or_default(), CallSignalKind::Offer { video, opaque: offer.opaque.clone().unwrap_or_default() }));
    }
    if let Some(answer) = &message.answer {
        records.push(record(answer.id.unwrap_or_default(), CallSignalKind::Answer { opaque: answer.opaque.clone().unwrap_or_default() }));
    }
    if let Some(first) = message.ice_update.first() {
        let candidates = message.ice_update.iter().filter_map(|update| update.opaque.clone()).collect();
        records.push(record(first.id.unwrap_or_default(), CallSignalKind::Ice { candidates }));
    }
    if let Some(busy) = &message.busy {
        records.push(record(busy.id.unwrap_or_default(), CallSignalKind::Busy));
    }
    if let Some(hangup) = &message.hangup {
        records.push(record(
            hangup.id.unwrap_or_default(),
            CallSignalKind::Hangup { kind: hangup.r#type() as u32, device: hangup.device_id },
        ));
    }
    if let Some(opaque) = &message.opaque {
        records.push(record(
            0,
            CallSignalKind::Opaque {
                data: opaque.data.clone().unwrap_or_default(),
                urgent: opaque.urgency() == call_message::opaque::Urgency::HandleImmediately,
            },
        ));
    }
    records
}

fn call_message_of(call_id: u64, kind: CallSignalKind) -> CallMessage {
    let mut message = CallMessage::default();
    match kind {
        CallSignalKind::Offer { video, opaque } => {
            let kind = if video { call_message::offer::Type::OfferVideoCall } else { call_message::offer::Type::OfferAudioCall };
            message.offer = Some(call_message::Offer { id: Some(call_id), r#type: Some(kind as i32), opaque: Some(opaque) });
        }
        CallSignalKind::Answer { opaque } => message.answer = Some(call_message::Answer { id: Some(call_id), opaque: Some(opaque) }),
        CallSignalKind::Ice { candidates } => {
            message.ice_update =
                candidates.into_iter().map(|opaque| call_message::IceUpdate { id: Some(call_id), opaque: Some(opaque) }).collect()
        }
        CallSignalKind::Hangup { kind, device } => {
            message.hangup = Some(call_message::Hangup { id: Some(call_id), r#type: Some(kind as i32), device_id: device })
        }
        CallSignalKind::Busy => message.busy = Some(call_message::Busy { id: Some(call_id) }),
        CallSignalKind::Opaque { data, urgent } => {
            let urgency = if urgent { call_message::opaque::Urgency::HandleImmediately } else { call_message::opaque::Urgency::Droppable };
            message.opaque = Some(call_message::Opaque { data: Some(data), urgency: Some(urgency as i32) });
        }
    }
    message
}

fn person_contact(person: Person) -> ContactRecord {
    ContactRecord {
        id: person.aci.clone(),
        profile_id: person.aci,
        username: person.phone_number.clone().unwrap_or_default(),
        name: person.name.or(person.phone_number).unwrap_or_default(),
        avatar_url: person.avatar_ref,
        verified: false,
    }
}

fn signal_key(reference: &ConversationRef) -> CoreResult<ConversationKey> {
    let key = crate::conversation_key(reference)?;
    if key.service() != Service::Signal {
        return Err(CoreError::InvalidArgument { detail: "not a Signal conversation".into() });
    }
    Ok(key)
}

#[uniffi::export]
impl MessenfeurCore {
    /// Asks a question in a Signal conversation. Returns the poll as stored.
    pub fn send_poll(&self, reference: ConversationRef, question: String, options: Vec<String>, multiple: bool) -> CoreResult<MessageRecord> {
        signal_key(&reference)?;
        let options: Vec<String> = options.into_iter().map(|option| option.trim().to_owned()).filter(|option| !option.is_empty()).collect();
        if question.trim().is_empty() || options.len() < 2 {
            return Err(CoreError::InvalidArgument { detail: "a poll needs a question and two options".into() });
        }
        let body = MessageBody::Poll { question: question.trim().to_owned(), options, multiple, ended: false };
        self.send_with(reference, body, None, |_, _| {})
    }

    /// Votes on a poll, replacing the account's earlier vote; an empty list takes it back.
    /// Blocks on the network.
    pub fn vote_poll(&self, message_id: String, options: Vec<u32>) -> CoreResult<()> {
        let id = MessageId(message_id);
        let message = self.store().message(&id)?.ok_or_else(|| CoreError::NotFound { detail: id.0.clone() })?;
        let MessageBody::Poll { options: choices, multiple, ended, .. } = &message.body else {
            return Err(CoreError::InvalidArgument { detail: "not a poll".into() });
        };
        if *ended {
            return Err(CoreError::InvalidArgument { detail: "the poll is closed".into() });
        }
        let mut options: Vec<u32> = options.into_iter().filter(|option| (*option as usize) < choices.len()).collect();
        options.sort_unstable();
        options.dedup();
        if !multiple {
            options.truncate(1);
        }
        let previous = self
            .store()
            .poll_votes(&id)?
            .into_iter()
            .find(|(voter, _, _)| *voter == Sender::Me)
            .map(|(_, _, count)| count)
            .unwrap_or_default();
        let (target, client) = self.sent_signal_message(&message)?;
        client
            .vote(message.conversation.remote_id.clone(), target, options.clone(), previous + 1)
            .map_err(signal_error)?;
        self.store().set_poll_vote(&id, &Sender::Me, &options, previous + 1)?;
        self.notify(&[CoreChange::Conversation { reference: (&message.conversation).into() }]);
        Ok(())
    }

    /// Closes one of the account's polls. Blocks on the network.
    pub fn end_poll(&self, message_id: String) -> CoreResult<()> {
        let id = MessageId(message_id);
        let message = self.store().message(&id)?.ok_or_else(|| CoreError::NotFound { detail: id.0.clone() })?;
        let MessageBody::Poll { question, options, multiple, .. } = message.body.clone() else {
            return Err(CoreError::InvalidArgument { detail: "not a poll".into() });
        };
        if message.sender != Sender::Me {
            return Err(CoreError::InvalidArgument { detail: "only its author closes a poll".into() });
        }
        let (target, client) = self.sent_signal_message(&message)?;
        client.end_poll(message.conversation.remote_id.clone(), target.sent_at).map_err(signal_error)?;
        self.store().set_body(&id, &MessageBody::Poll { question, options, multiple, ended: true })?;
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
        Ok(())
    }

    /// Blocks the sender of a message request and deletes it. Blocks on the network.
    pub fn block_request(&self, reference: ConversationRef) -> CoreResult<()> {
        let key = signal_key(&reference)?;
        self.signal_client(&reference.account_id)?
            .answer_request(key.remote_id.clone(), RequestAnswer::BlockAndDelete)
            .map_err(signal_error)?;
        self.store().delete_conversation(&key)?;
        self.notify(&[CoreChange::Inbox]);
        Ok(())
    }

    /// Finds someone on Signal by phone number (international format) or username
    /// (`name.01`). Blocks on the network.
    pub fn signal_find(&self, account_id: String, query: String) -> CoreResult<Option<ContactRecord>> {
        let client = self.signal_client(&account_id)?;
        let query = query.trim().to_owned();
        let digits: String = query.chars().filter(|character| character.is_ascii_digit()).collect();
        let phone = query.starts_with('+') && digits.len() >= 6
            && query.chars().all(|character| character.is_ascii_digit() || " +-().".contains(character));
        let found = if phone { client.find_by_phone(format!("+{digits}")) } else { client.find_by_username(query) };
        Ok(found.map_err(signal_error)?.map(person_contact))
    }

    /// Creates a Signal group with these people; the account is its administrator. People
    /// whose profile Signal shares with the account join at once, the others are invited.
    /// Blocks on the network.
    pub fn signal_create_group(&self, account_id: String, title: String, people: Vec<ContactRecord>, avatar: Option<Vec<u8>>) -> CoreResult<ConversationRef> {
        if title.trim().is_empty() {
            return Err(CoreError::InvalidArgument { detail: "a group needs a name".into() });
        }
        let account = crate::account_id_of(&account_id)?;
        let client = self.signal_client(&account_id)?;
        let members: Vec<String> = people.iter().map(|person| person.id.clone()).collect();
        let remote_id = client.create_group(title.trim().to_owned(), members, avatar, 0).map_err(signal_error)?;
        let key = ConversationKey::new(account, remote_id);
        {
            let store = self.store();
            if store.conversation(&key)?.is_none() {
                store.upsert_conversation(&Conversation {
                    key: key.clone(),
                    kind: ConversationKind::Group,
                    title: Some(title.trim().to_owned()),
                    participants: people
                        .iter()
                        .map(|person| Participant {
                            remote_id: person.id.clone(),
                            display_name: Some(person.name.clone()).filter(|name| !name.is_empty()),
                            handle: Some(person.username.clone()).filter(|handle| !handle.is_empty()),
                            avatar_ref: person.avatar_url.clone(),
                        })
                        .collect(),
                    last_activity_ms: now_ms(),
                    unread_count: 0,
                    muted: false,
                    pinned: false,
                    archived: false,
                    request: false,
                })?;
            }
            store.accept_request(&key)?;
        }
        self.notify(&[CoreChange::Inbox]);
        Ok((&key).into())
    }

    /// A Signal group's members, roles and what the account may change. Blocks on the network
    /// for names not known yet.
    pub fn signal_group(&self, reference: ConversationRef) -> CoreResult<GroupDetailsRecord> {
        let key = signal_key(&reference)?;
        let details = self.signal_client(&reference.account_id)?.group(key.remote_id).map_err(signal_error)?;
        let own = key.account.local().to_owned();
        Ok(GroupDetailsRecord {
            title: details.title,
            description: details.description,
            members: details
                .members
                .into_iter()
                .map(|member| GroupMemberRecord {
                    me: member.person.aci == own,
                    id: member.person.aci,
                    name: member.person.name,
                    phone_number: member.person.phone_number,
                    avatar_url: member.person.avatar_ref,
                    admin: member.admin,
                    pending: member.pending,
                })
                .collect(),
            own_admin: details.own_admin,
            invited: details.invited,
            can_edit: details.can_edit,
            can_add: details.can_add,
        })
    }

    /// Changes a Signal group. Blocks on the network.
    pub fn signal_edit_group(&self, reference: ConversationRef, change: GroupChangeRecord) -> CoreResult<()> {
        let key = signal_key(&reference)?;
        let change = match change {
            GroupChangeRecord::Title { title } => GroupChange::Title(title.trim().to_owned()),
            GroupChangeRecord::Description { text } => GroupChange::Description(text.trim().to_owned()),
            GroupChangeRecord::Avatar { image } => GroupChange::Avatar(image),
            GroupChangeRecord::Add { people } => GroupChange::Add(people),
            GroupChangeRecord::Remove { person } => GroupChange::Remove(person),
            GroupChangeRecord::Admin { person, admin } => GroupChange::Admin(person, admin),
        };
        self.signal_client(&reference.account_id)?.edit_group(key.remote_id, change).map_err(signal_error)?;
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
        Ok(())
    }

    /// The stories of the Signal accounts still showing, newest first.
    pub fn stories(&self) -> CoreResult<Vec<StoryRecord>> {
        let store = self.store();
        let now = now_ms();
        store.delete_old_stories(now)?;
        let mut stories = Vec::new();
        for account in store.accounts()?.into_iter().filter(|account| account.service == Service::Signal) {
            stories.extend(store.stories(&account.id, now)?.into_iter().map(StoryRecord::from));
        }
        stories.sort_by(|a, b| b.sent_at_ms.cmp(&a.sent_at_ms));
        Ok(stories)
    }

    /// Marks a story seen, here and on the account's other devices, and tells its author if
    /// the account sends view receipts.
    pub fn mark_story_viewed(&self, account_id: String, remote_id: String) -> CoreResult<()> {
        let account = crate::account_id_of(&account_id)?;
        if self.store().set_story_viewed(&account, &remote_id)? {
            if let (Some(key), Some(client)) = (MessageKey::parse(&remote_id), self.signal.client(&account)) {
                client.story_viewed(key.author, key.sent_at);
            }
            self.notify(&[CoreChange::Stories]);
        }
        Ok(())
    }

    /// Answers a story in the direct conversation with its author. Returns that conversation.
    pub fn reply_to_story(&self, account_id: String, remote_id: String, text: String) -> CoreResult<ConversationRef> {
        let account = crate::account_id_of(&account_id)?;
        let story = self.store().story(&account, &remote_id)?.ok_or_else(|| CoreError::NotFound { detail: "story".into() })?;
        let Sender::Participant(author) = story.author else {
            return Err(CoreError::InvalidArgument { detail: "a story of the account itself".into() });
        };
        if !story.allows_replies {
            return Err(CoreError::InvalidArgument { detail: "this story takes no replies".into() });
        }
        let reference = self.signal_conversation_with(
            account_id,
            ContactRecord { id: author.clone(), profile_id: author, username: String::new(), name: String::new(), avatar_url: None, verified: false },
        )?;
        self.send_text(reference.clone(), text, Some(format!("{STORY_PREFIX}{remote_id}")))?;
        Ok(reference)
    }

    /// Posts a story to the account's connections. Blocks on the network.
    pub fn post_story(&self, account_id: String, story: OutgoingStoryRecord) -> CoreResult<()> {
        let story = match story {
            OutgoingStoryRecord::Text { text, background, foreground } => {
                if text.trim().is_empty() {
                    return Err(CoreError::InvalidArgument { detail: "empty story".into() });
                }
                OutgoingStory::Text { text, background, foreground }
            }
            OutgoingStoryRecord::Media { mime_type, data, width, height } => OutgoingStory::Media(OutgoingAttachment {
                mime_type,
                file_name: None,
                data,
                width,
                height,
                voice: false,
                gif: false,
            }),
        };
        self.signal_client(&account_id)?.send_story(story, now_ms() as u64).map_err(signal_error)
    }

    /// Sends call signaling to someone: to the device that called, or to all of theirs.
    /// Blocks on the network.
    pub fn signal_call_send(&self, account_id: String, peer: String, device: Option<u32>, call_id: u64, kind: CallSignalKind) -> CoreResult<()> {
        self.signal_client(&account_id)?.call_send(peer, device, call_message_of(call_id, kind)).map_err(signal_error)
    }

    /// The identity keys a call with this person is bound to. Blocks on the network.
    pub fn signal_call_identities(&self, account_id: String, peer: String) -> CoreResult<CallIdentitiesRecord> {
        let (own, peer, local_device) = self.signal_client(&account_id)?.call_identities(peer).map_err(signal_error)?;
        Ok(CallIdentitiesRecord { own, peer, local_device })
    }

    /// Relays for calls, valid for a while. Blocks on the network.
    pub fn signal_call_relays(&self, account_id: String) -> CoreResult<Vec<TurnRelayRecord>> {
        Ok(self
            .signal_client(&account_id)?
            .call_relays()
            .map_err(signal_error)?
            .into_iter()
            .map(|relay| TurnRelayRecord { urls: relay.urls, username: relay.username, password: relay.password })
            .collect())
    }

    /// Records a finished one-to-one call in its conversation and tells the account's other
    /// devices. `incoming` when the person called.
    pub fn signal_record_call(&self, account_id: String, peer: String, call_id: u64, video: bool, incoming: bool, answered: bool, declined: bool, at_ms: i64) -> CoreResult<()> {
        let account = crate::account_id_of(&account_id)?;
        let outcome = if answered {
            CallOutcome::Answered
        } else if declined {
            CallOutcome::Declined
        } else {
            CallOutcome::Missed
        };
        let changes = self.store_call(&account, &peer, call_id, at_ms, video, incoming, outcome)?;
        if let Some(client) = self.signal.client(&account) {
            client.call_event(peer, call_id, at_ms as u64, video, incoming, answered);
        }
        self.notify(&changes);
        Ok(())
    }
}

impl MessenfeurCore {
    /// Stores a call as a message of the direct conversation (one per call id).
    pub(crate) fn store_call(&self, account: &AccountId, peer: &str, call_id: u64, at_ms: i64, video: bool, incoming: bool, outcome: CallOutcome) -> CoreResult<Vec<CoreChange>> {
        let key = ConversationKey::new(account.clone(), peer.to_owned());
        self.ensure_signal_direct(&key)?;
        let id = MessageId(format!("signal:call:{call_id}"));
        let body = MessageBody::Call { video, outcome };
        let store = self.store();
        match store.message(&id)? {
            Some(_) => store.set_body(&id, &body)?,
            None => {
                store.insert_message(&Message {
                    id: id.clone(),
                    conversation: key.clone(),
                    remote_id: None,
                    sender: if incoming { Sender::Participant(peer.to_owned()) } else { Sender::Me },
                    sent_at_ms: at_ms,
                    body,
                    state: if incoming { MessageState::Received } else { MessageState::Sent },
                    reply_to: None,
                    reactions: Vec::new(),
                })?;
                if incoming && outcome == CallOutcome::Missed {
                    store.increment_unread(&key)?;
                }
            }
        }
        Ok(vec![CoreChange::Inbox, CoreChange::Conversation { reference: (&key).into() }])
    }

    pub(crate) fn ensure_signal_direct(&self, key: &ConversationKey) -> CoreResult<()> {
        let store = self.store();
        if store.conversation(key)?.is_none() && group_of_remote_id(&key.remote_id).is_none() {
            store.upsert_conversation(&Conversation {
                key: key.clone(),
                kind: ConversationKind::Direct,
                title: None,
                participants: vec![Participant { remote_id: key.remote_id.clone(), display_name: None, handle: None, avatar_ref: None }],
                last_activity_ms: 0,
                unread_count: 0,
                muted: false,
                pinned: false,
                archived: false,
                request: false,
            })?;
        }
        Ok(())
    }
}
