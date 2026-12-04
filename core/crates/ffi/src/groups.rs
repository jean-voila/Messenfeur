//! Groups on every service that has them: members, roles, and the changes the account may
//! make. The service decides; the core only offers what it allows.

use crate::telegram::telegram_error;
use crate::{ConversationRef, CoreChange, CoreError, CoreResult, GroupChangeRecord, GroupDetailsRecord, GroupMemberRecord, MessenfeurCore};
use messenfeur_model::Service;
use serde_json::{Value, json};

#[uniffi::export]
impl MessenfeurCore {
    /// A group's members, roles and what the account may change. Blocks on the network.
    pub fn group_details(&self, reference: ConversationRef) -> CoreResult<GroupDetailsRecord> {
        let key = crate::conversation_key(&reference)?;
        match key.service() {
            Service::Signal => self.signal_group(reference),
            Service::WhatsApp => {
                let details = self.whatsapp_group(&reference.account_id, &key.remote_id)?;
                let avatars = self.known_avatars(&reference);
                let own_admin = details.own_admin;
                Ok(GroupDetailsRecord {
                    title: details.title,
                    description: Some(details.description).filter(|text| !text.is_empty()),
                    members: details
                        .people
                        .into_iter()
                        .map(|person| GroupMemberRecord {
                            avatar_url: avatars.iter().find(|(id, _)| id == &person.id).and_then(|(_, avatar)| avatar.clone()),
                            id: person.id,
                            name: Some(person.name).filter(|name| !name.is_empty()),
                            phone_number: Some(person.handle).filter(|handle| !handle.is_empty()),
                            admin: person.admin,
                            owner: person.owner,
                            pending: false,
                            me: person.me,
                        })
                        .collect(),
                    own_admin,
                    invited: false,
                    can_edit: own_admin || !details.locked,
                    can_add: own_admin || !details.admins_add,
                    can_manage: own_admin,
                    can_delete_others: own_admin,
                    own_owner: details.own_owner,
                    can_transfer: false,
                    has_description: true,
                })
            }
            Service::Telegram => self.telegram_group(&reference),
            _ => Err(CoreError::InvalidArgument { detail: "this conversation has no group details".into() }),
        }
    }

    /// Changes a group: title, description, picture, members, admins, leaving, ownership.
    /// Blocks on the network.
    pub fn edit_group(&self, reference: ConversationRef, change: GroupChangeRecord) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        match key.service() {
            Service::Signal => return self.signal_edit_group(reference, change),
            Service::WhatsApp => {
                let account = reference.account_id.as_str();
                let chat = key.remote_id.as_str();
                match &change {
                    GroupChangeRecord::Avatar { image: Some(image) } => {
                        self.whatsapp_call_data(account, "group.edit", json!({ "chat": chat, "op": "photo" }), image)?;
                    }
                    GroupChangeRecord::Owner { .. } => {
                        return Err(CoreError::InvalidArgument { detail: "WhatsApp groups cannot be handed over".into() });
                    }
                    other => {
                        let (op, text, people) = match other {
                            GroupChangeRecord::Title { title } => ("title", title.trim().to_owned(), vec![]),
                            GroupChangeRecord::Description { text } => ("description", text.trim().to_owned(), vec![]),
                            GroupChangeRecord::Avatar { image: None } => ("photo", String::new(), vec![]),
                            GroupChangeRecord::Add { people } => ("add", String::new(), people.clone()),
                            GroupChangeRecord::Remove { person } => ("remove", String::new(), vec![person.clone()]),
                            GroupChangeRecord::Admin { person, admin: true } => ("promote", String::new(), vec![person.clone()]),
                            GroupChangeRecord::Admin { person, admin: false } => ("demote", String::new(), vec![person.clone()]),
                            GroupChangeRecord::Leave => ("leave", String::new(), vec![]),
                            _ => unreachable!(),
                        };
                        if op == "photo" {
                            self.whatsapp_call_data(account, "group.edit", json!({ "chat": chat, "op": "photo" }), &[])?;
                        } else {
                            self.whatsapp_call(account, "group.edit", json!({ "chat": chat, "op": op, "text": text, "people": people }))?;
                        }
                    }
                }
                if let GroupChangeRecord::Title { title } = &change {
                    self.store().set_title(&key, Some(title.trim()).filter(|title| !title.is_empty()))?;
                }
            }
            Service::Telegram => self.telegram_edit_group(&reference, change)?,
            _ => return Err(CoreError::InvalidArgument { detail: "this conversation is not a group".into() }),
        }
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
        Ok(())
    }
}

impl MessenfeurCore {
    /// The pictures the core knows for a conversation's members.
    fn known_avatars(&self, reference: &ConversationRef) -> Vec<(String, Option<String>)> {
        let Ok(key) = crate::conversation_key(reference) else { return Vec::new() };
        self.store()
            .conversation(&key)
            .ok()
            .flatten()
            .map(|conversation| conversation.participants.into_iter().map(|person| (person.remote_id, person.avatar_ref)).collect())
            .unwrap_or_default()
    }

    fn telegram_chat(&self, reference: &ConversationRef) -> CoreResult<(std::sync::Arc<crate::telegram::Session>, i64, Value)> {
        let key = crate::conversation_key(reference)?;
        let session = self.telegram_session(&reference.account_id)?;
        let chat_id: i64 = key.remote_id.parse().map_err(|_| CoreError::InvalidArgument { detail: key.remote_id.clone() })?;
        let chat = session.tdlib().call(json!({ "@type": "getChat", "chat_id": chat_id })).map_err(telegram_error)?;
        Ok((session, chat_id, chat))
    }

    fn telegram_group(&self, reference: &ConversationRef) -> CoreResult<GroupDetailsRecord> {
        let (session, _, chat) = self.telegram_chat(reference)?;
        let me = crate::conversation_key(reference)?.account.local().parse::<i64>().unwrap_or_default();
        let client = session.tdlib();
        let (description, members) = match chat["type"]["@type"].as_str() {
            Some("chatTypeBasicGroup") => {
                let id = chat["type"]["basic_group_id"].as_i64().unwrap_or_default();
                let full = client.call(json!({ "@type": "getBasicGroupFullInfo", "basic_group_id": id })).map_err(telegram_error)?;
                (full["description"].as_str().unwrap_or_default().to_owned(), full["members"].as_array().cloned().unwrap_or_default())
            }
            Some("chatTypeSupergroup") => {
                let id = chat["type"]["supergroup_id"].as_i64().unwrap_or_default();
                let full = client.call(json!({ "@type": "getSupergroupFullInfo", "supergroup_id": id })).map_err(telegram_error)?;
                let list = client
                    .call(json!({ "@type": "getSupergroupMembers", "supergroup_id": id, "filter": { "@type": "supergroupMembersFilterRecent" }, "offset": 0, "limit": 200 }))
                    .map_err(telegram_error)?;
                (full["description"].as_str().unwrap_or_default().to_owned(), list["members"].as_array().cloned().unwrap_or_default())
            }
            _ => return Err(CoreError::InvalidArgument { detail: "not a group".into() }),
        };
        let mut own_status = Value::Null;
        let mut records = Vec::new();
        for member in &members {
            let Some(user_id) = member["member_id"]["user_id"].as_i64() else { continue };
            let status = member["status"]["@type"].as_str().unwrap_or_default();
            if matches!(status, "chatMemberStatusLeft" | "chatMemberStatusBanned") {
                continue;
            }
            if user_id == me {
                own_status = member["status"].clone();
            }
            let person = self.telegram_user(&session, user_id);
            records.push(GroupMemberRecord {
                id: user_id.to_string(),
                name: person.as_ref().and_then(|person| person.display_name.clone()),
                phone_number: person.as_ref().and_then(|person| person.handle.clone()),
                avatar_url: person.as_ref().and_then(|person| person.avatar_ref.clone()),
                admin: matches!(status, "chatMemberStatusAdministrator" | "chatMemberStatusCreator"),
                owner: status == "chatMemberStatusCreator",
                pending: false,
                me: user_id == me,
            });
        }
        let own = own_status["@type"].as_str().unwrap_or_default();
        let owner = own == "chatMemberStatusCreator";
        let rights = &own_status["rights"];
        let permissions = &chat["permissions"];
        let right = |name: &str| owner || rights[name].as_bool() == Some(true);
        let supergroup = chat["type"]["@type"] == "chatTypeSupergroup";
        Ok(GroupDetailsRecord {
            title: chat["title"].as_str().unwrap_or_default().to_owned(),
            description: Some(description).filter(|text| !text.is_empty()),
            members: records,
            own_admin: owner || own == "chatMemberStatusAdministrator",
            invited: false,
            can_edit: right("can_change_info") || permissions["can_change_info"].as_bool() == Some(true),
            can_add: right("can_invite_users") || permissions["can_invite_users"].as_bool() == Some(true),
            can_manage: right("can_restrict_members") || right("can_promote_members"),
            can_delete_others: right("can_delete_messages"),
            own_owner: owner,
            can_transfer: owner && supergroup,
            has_description: true,
        })
    }

    fn telegram_edit_group(&self, reference: &ConversationRef, change: GroupChangeRecord) -> CoreResult<()> {
        let (session, chat_id, chat) = self.telegram_chat(reference)?;
        let client = session.tdlib();
        let sender = |person: &str| -> CoreResult<Value> {
            let id: i64 = person.parse().map_err(|_| CoreError::InvalidArgument { detail: person.to_owned() })?;
            Ok(json!({ "@type": "messageSenderUser", "user_id": id }))
        };
        let result = match change {
            GroupChangeRecord::Title { title } => client.call(json!({ "@type": "setChatTitle", "chat_id": chat_id, "title": title.trim() })),
            GroupChangeRecord::Description { text } => {
                client.call(json!({ "@type": "setChatDescription", "chat_id": chat_id, "description": text.trim() }))
            }
            GroupChangeRecord::Avatar { image: None } => client.call(json!({ "@type": "setChatPhoto", "chat_id": chat_id, "photo": null })),
            GroupChangeRecord::Avatar { image: Some(image) } => {
                // TDLib uploads from a file: written in its own directory, deleted afterwards.
                let path = session.directory().join(format!("group-photo-{}.jpg", uuid::Uuid::new_v4().simple()));
                std::fs::write(&path, &image).map_err(|error| CoreError::Storage { detail: error.to_string() })?;
                let result = client.call(json!({
                    "@type": "setChatPhoto", "chat_id": chat_id,
                    "photo": { "@type": "inputChatPhotoStatic", "photo": { "@type": "inputFileLocal", "path": path.to_string_lossy() } }
                }));
                let cleanup = path.clone();
                std::thread::spawn(move || {
                    std::thread::sleep(std::time::Duration::from_secs(120));
                    let _ = std::fs::remove_file(cleanup);
                });
                result
            }
            GroupChangeRecord::Add { people } => {
                let ids: Vec<i64> = people.iter().filter_map(|person| person.parse().ok()).collect();
                if chat["type"]["@type"] == "chatTypeBasicGroup" {
                    let mut result = Ok(Value::Null);
                    for id in ids {
                        result = client.call(json!({ "@type": "addChatMember", "chat_id": chat_id, "user_id": id, "forward_limit": 50 }));
                        if result.is_err() {
                            break;
                        }
                    }
                    result
                } else {
                    client.call(json!({ "@type": "addChatMembers", "chat_id": chat_id, "user_ids": ids }))
                }
            }
            GroupChangeRecord::Remove { person } => client.call(json!({
                "@type": "banChatMember", "chat_id": chat_id, "member_id": sender(&person)?, "banned_until_date": 0, "revoke_messages": false
            })),
            GroupChangeRecord::Admin { person, admin } => {
                let status = if admin {
                    json!({ "@type": "chatMemberStatusAdministrator", "can_be_edited": true, "rights": {
                        "@type": "chatAdministratorRights", "can_manage_chat": true, "can_change_info": true, "can_delete_messages": true,
                        "can_invite_users": true, "can_restrict_members": true, "can_pin_messages": true, "can_manage_video_chats": true,
                        "can_promote_members": false
                    } })
                } else {
                    json!({ "@type": "chatMemberStatusMember", "member_until_date": 0 })
                };
                client.call(json!({ "@type": "setChatMemberStatus", "chat_id": chat_id, "member_id": sender(&person)?, "status": status }))
            }
            GroupChangeRecord::Leave => client.call(json!({ "@type": "leaveChat", "chat_id": chat_id })),
            GroupChangeRecord::Owner { person, password } => {
                let id: i64 = person.parse().map_err(|_| CoreError::InvalidArgument { detail: person.clone() })?;
                client.call(json!({ "@type": "transferChatOwnership", "chat_id": chat_id, "user_id": id, "password": password }))
            }
        };
        result.map(|_| ()).map_err(telegram_error)
    }

    pub(crate) fn telegram_block(&self, account_id: &str, person: &str, blocked: bool) -> CoreResult<()> {
        let session = self.telegram_session(account_id)?;
        let id: i64 = person.parse().map_err(|_| CoreError::InvalidArgument { detail: person.to_owned() })?;
        let list = if blocked { json!({ "@type": "blockListMain" }) } else { Value::Null };
        session
            .tdlib()
            .call(json!({ "@type": "setMessageSenderBlockList", "sender_id": { "@type": "messageSenderUser", "user_id": id }, "block_list": list }))
            .map(|_| ())
            .map_err(telegram_error)
    }
}
