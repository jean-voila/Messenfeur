//! Messenfeur: what Messenfeur needs from Signal's servers beyond upstream presage.
//!
//! - group management through the groups server (create, title, description, avatar,
//!   members, roles, invitations, leave, disappearing-message timer);
//! - the account's identity key and a contact's, for calls;
//! - stories sent to a list of people;
//! - the transfer archive a primary device uploads when it links a new device with its
//!   message history.

use super::*;
use libsignal_service::groups_v2::{
    AccessControl as GroupAccessControl, AccessRequired, GroupMemberCandidate, GroupOperations, Role,
};
use libsignal_service::push_service::HttpAuthOverride;
use libsignal_service::configuration::Endpoint;
use libsignal_service::proto::group_change::{actions, Actions};
use reqwest::Method;

/// A change to a group, made by the account.
#[derive(Debug, Clone)]
pub enum GroupEdit {
    Title(String),
    /// Empty clears it.
    Description(String),
    /// `None` removes the picture.
    Avatar(Option<Vec<u8>>),
    AddMembers(Vec<Aci>),
    RemoveMember(Aci),
    /// Makes a member an administrator, or not.
    SetAdmin(Aci, bool),
    /// Seconds, 0 to turn it off.
    Timer(u32),
    Leave,
    /// Accepts the invitation to a group the account was added to.
    AcceptInvitation,
    /// Turns the invitation down.
    DeclineInvitation,
}

/// What the primary device did with the message history after linking.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TransferArchive {
    /// Uploaded: the archive is on CDN `cdn` under `key`.
    Ready { cdn: u32, key: String },
    /// The person asked to link again.
    Relink,
    /// The person chose to continue without the history.
    NoUpload,
    /// Nothing yet; ask again.
    Waiting,
}

#[derive(Deserialize)]
struct TransferArchiveResponse {
    cdn: Option<u32>,
    key: Option<String>,
    error: Option<String>,
}

impl<S: Store> Manager<S, Registered> {
    /// The account's own identity public key, serialized as libsignal does.
    pub async fn own_identity_key(&self) -> Result<Vec<u8>, Error<S::Error>> {
        let pair = self.store.aci_protocol_store().get_identity_key_pair().await?;
        Ok(pair.identity_key().serialize().to_vec())
    }

    /// A contact's identity public key, once a session established it.
    pub async fn peer_identity_key(&self, aci: Aci) -> Result<Option<Vec<u8>>, Error<S::Error>> {
        let address = ProtocolAddress::new(aci.service_id_string(), *DEFAULT_DEVICE_ID);
        Ok(self
            .store
            .aci_protocol_store()
            .get_identity(&address)
            .await?
            .map(|key| key.serialize().to_vec()))
    }

    /// The credential proving a profile key to the groups server; `None` when the person's
    /// profile key is unknown or the server does not give one.
    async fn profile_key_credential(
        &self,
        aci: Aci,
        profile_key: ProfileKey,
    ) -> Option<libsignal_service::zkgroup::profiles::ExpiringProfileKeyCredential> {
        let params = self.state.service_configuration().zkgroup_server_public_params;
        let mut websocket = self.identified_websocket(false).await.ok()?;
        websocket
            .retrieve_expiring_profile_key_credential(&mut rng(), aci, profile_key, &params)
            .await
            .map_err(|error| warn!(%error, "no profile key credential"))
            .ok()
    }

    async fn refresh_group(&mut self, master_key: GroupMasterKeyBytes) -> Result<Group, Error<S::Error>> {
        let mut groups_manager = Box::pin(self.groups_manager()).await?;
        let encrypted = groups_manager.fetch_encrypted_group(&mut rng(), &master_key).await?;
        let group = decrypt_group(&master_key, encrypted)?;
        self.store.save_group(master_key, group.clone()).await?;
        Ok(group.into())
    }

    /// Creates a group with the account as its administrator. People whose profile key is
    /// known join at once; the others are invited. Returns the group's master key.
    pub async fn create_group(
        &mut self,
        title: &str,
        members: &[Aci],
        avatar: Option<Vec<u8>>,
        timer_seconds: u32,
    ) -> Result<GroupMasterKeyBytes, Error<S::Error>> {
        let mut master_key: GroupMasterKeyBytes = [0; 32];
        rand::RngCore::fill_bytes(&mut rng(), &mut master_key);
        let secret_params = GroupSecretParams::derive_from_master_key(GroupMasterKey::new(master_key));
        let operations = GroupOperations::new(secret_params);
        let params = self.state.service_configuration().zkgroup_server_public_params;

        let own = self.state.data.service_ids.aci();
        let own_credential = self
            .profile_key_credential(own, self.state.data.profile_key())
            .await
            .ok_or(Error::ServiceError(ServiceError::GroupsV2Error))?;
        let mut candidates = Vec::new();
        for aci in members.iter().filter(|aci| **aci != own) {
            let profile_key = self.store.profile_key(&ServiceId::Aci(*aci)).await?;
            let credential = match profile_key {
                Some(key) => self.profile_key_credential(*aci, key).await,
                None => None,
            };
            candidates.push(GroupMemberCandidate { service_id: ServiceId::Aci(*aci), credential });
        }

        let mut groups_manager = Box::pin(self.groups_manager()).await?;
        let avatar_url = match avatar {
            Some(bytes) if !bytes.is_empty() => groups_manager.upload_avatar(&mut rng(), &master_key, &bytes).await?,
            _ => String::new(),
        };
        let access = GroupAccessControl {
            attributes: AccessRequired::Member,
            members: AccessRequired::Member,
            add_from_invite_link: AccessRequired::Unsatisfiable,
            member_label: AccessRequired::Member,
        };
        let timer = (timer_seconds > 0).then_some(libsignal_service::prelude::Timer { duration: timer_seconds });
        let group = operations
            .encrypt_group_with_credentials(
                title,
                None,
                timer.as_ref(),
                Some(&access),
                &own_credential,
                &candidates,
                &params,
                avatar_url,
                &mut rng(),
            )
            .map_err(|_| Error::ServiceError(ServiceError::GroupsV2Error))?;
        groups_manager.create_group(&mut rng(), &master_key, group).await?;
        self.refresh_group(master_key).await?;

        // The members learn about the group from a message carrying its key.
        let announce = DataMessage {
            group_v2: Some(GroupContextV2 { master_key: Some(master_key.to_vec()), revision: Some(0), group_change: None }),
            ..Default::default()
        };
        let timestamp = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() as u64;
        if let Err(error) = self.send_message_to_group(&master_key, announce, timestamp).await {
            warn!(%error, "the new group could not be announced to every member");
        }
        Ok(master_key)
    }

    /// Changes a group on the groups server, stores its new state and tells its members.
    pub async fn edit_group(&mut self, master_key: GroupMasterKeyBytes, edit: GroupEdit) -> Result<(), Error<S::Error>> {
        let stored = self.store.group(master_key).await?.ok_or(Error::UnknownGroup)?;
        let secret_params = GroupSecretParams::derive_from_master_key(GroupMasterKey::new(master_key));
        let operations = GroupOperations::new(secret_params);
        let params = self.state.service_configuration().zkgroup_server_public_params;
        let own = self.state.data.service_ids.aci();
        let invalid = |_| Error::ServiceError(ServiceError::GroupsV2Error);

        let mut actions = Actions { version: stored.revision + 1, ..Default::default() };
        let mut groups_manager = Box::pin(self.groups_manager()).await?;
        let leaving = matches!(edit, GroupEdit::Leave | GroupEdit::DeclineInvitation);
        match edit {
            GroupEdit::Title(title) => actions.modify_title = Some(operations.build_modify_title_action(&title, &mut rng())),
            GroupEdit::Description(text) => {
                actions.modify_description = Some(operations.build_modify_description_action(&text, &mut rng()))
            }
            GroupEdit::Avatar(avatar) => {
                let key = match avatar {
                    Some(bytes) if !bytes.is_empty() => groups_manager.upload_avatar(&mut rng(), &master_key, &bytes).await?,
                    _ => String::new(),
                };
                actions.modify_avatar = Some(operations.build_modify_avatar_action(key));
            }
            GroupEdit::AddMembers(members) => {
                for aci in members {
                    if stored.members.iter().any(|member| member.aci == aci) {
                        continue;
                    }
                    let credential = match self.store.profile_key(&ServiceId::Aci(aci)).await? {
                        Some(key) => self.profile_key_credential(aci, key).await,
                        None => None,
                    };
                    match credential {
                        Some(credential) => actions.add_members.push(operations.build_add_member_action_with_credential(
                            &credential,
                            Role::Default,
                            &params,
                        )),
                        None => actions.add_members_pending_profile_key.push(
                            operations.build_add_pending_member_action(ServiceId::Aci(aci), own, Role::Default).map_err(invalid)?,
                        ),
                    }
                }
            }
            GroupEdit::RemoveMember(aci) => {
                if stored.members.iter().any(|member| member.aci == aci) {
                    actions.delete_members.push(operations.build_remove_member_action(aci).map_err(invalid)?);
                } else {
                    actions
                        .delete_members_pending_profile_key
                        .push(operations.build_remove_pending_member_action(ServiceId::Aci(aci)).map_err(invalid)?);
                }
            }
            GroupEdit::SetAdmin(aci, admin) => actions.modify_member_roles.push(
                operations
                    .build_modify_member_role_action(aci, if admin { Role::Administrator } else { Role::Default })
                    .map_err(invalid)?,
            ),
            GroupEdit::Timer(seconds) => {
                actions.modify_disappearing_message_timer =
                    Some(operations.build_modify_disappearing_messages_timer_action(seconds, &mut rng()))
            }
            GroupEdit::Leave => actions.delete_members.push(operations.build_remove_member_action(own).map_err(invalid)?),
            GroupEdit::DeclineInvitation => actions
                .delete_members_pending_profile_key
                .push(operations.build_remove_pending_member_action(ServiceId::Aci(own)).map_err(invalid)?),
            GroupEdit::AcceptInvitation => {
                let credential = self
                    .profile_key_credential(own, self.state.data.profile_key())
                    .await
                    .ok_or(Error::ServiceError(ServiceError::GroupsV2Error))?;
                actions.promote_members_pending_profile_key.push(actions::PromoteMemberPendingProfileKeyAction {
                    presentation: operations.create_member_presentation(&params, &credential),
                    ..Default::default()
                });
            }
        }
        let change = groups_manager.modify_group(&mut rng(), &master_key, actions).await?;
        let revision = stored.revision + 1;

        let message = DataMessage {
            group_v2: Some(GroupContextV2 {
                master_key: Some(master_key.to_vec()),
                revision: Some(revision),
                group_change: Some(change.encode_to_vec()),
            }),
            ..Default::default()
        };
        let timestamp = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() as u64;
        // Sent before the new state is stored, so a member removed now still hears of it.
        if let Err(error) = self.send_message_to_group(&master_key, message, timestamp).await {
            warn!(%error, "the group change could not be sent to every member");
        }
        if leaving {
            self.store.mark_group_left(master_key).await?;
        } else {
            self.refresh_group(master_key).await?;
        }
        Ok(())
    }

    /// Sends a story to each of `recipients` (a person's own story goes to their
    /// connections). Stories are always sealed sender.
    pub async fn send_story(
        &mut self,
        recipients: &[Aci],
        story: StoryMessage,
        timestamp: u64,
    ) -> Result<usize, Error<S::Error>> {
        let mut sender = self.new_message_sender().await?;
        let certificate = self.sender_certificate().await?;
        let mut delivered = 0;
        for aci in recipients {
            let recipient = ServiceId::Aci(*aci);
            // Stories need no access key: the certificate seals the sender.
            let access = UnidentifiedAccess { key: vec![0; 16], certificate: certificate.clone() };
            match sender.send_story(&recipient, &access, ContentBody::StoryMessage(story.clone()), timestamp).await {
                Ok(_) => delivered += 1,
                Err(error) => warn!(%error, "story not delivered to one recipient"),
            }
        }
        // The account's other devices show the story too.
        let sent = sync_message::Sent {
            timestamp: Some(timestamp),
            story_message: Some(story),
            story_message_recipients: recipients
                .iter()
                .map(|aci| sync_message::sent::StoryMessageRecipient {
                    destination_service_id: Some(aci.service_id_string()),
                    distribution_list_ids: vec![MY_STORY_DISTRIBUTION_ID.to_owned()],
                    is_allowed_to_reply: Some(true),
                    ..Default::default()
                })
                .collect(),
            ..Default::default()
        };
        let sync = SyncMessage { content: Some(SyncContent::Sent(sent)), ..SyncMessage::with_padding(&mut rng()) };
        sender.send_sync_message(sync).await?;
        Ok(delivered)
    }

    /// Asks whether the primary device uploaded the message history for this newly linked
    /// device, waiting up to `timeout_secs` on the server.
    pub async fn transfer_archive(&self, timeout_secs: u32) -> Result<TransferArchive, Error<S::Error>> {
        let response = self
            .identified_push_service()
            .request(
                Method::GET,
                Endpoint::service(format!("/v1/devices/transfer_archive?timeout={timeout_secs}")),
                HttpAuthOverride::NoOverride,
            )?
            .send()
            .await
            .map_err(ServiceError::from)?;
        if response.status() == reqwest::StatusCode::NO_CONTENT {
            return Ok(TransferArchive::Waiting);
        }
        let response = response.error_for_status().map_err(ServiceError::from)?;
        let body: TransferArchiveResponse = response.json().await.map_err(ServiceError::from)?;
        Ok(match (body.cdn, body.key, body.error.as_deref()) {
            (Some(cdn), Some(key), _) => TransferArchive::Ready { cdn, key },
            (_, _, Some("RELINK_REQUESTED")) => TransferArchive::Relink,
            (_, _, Some(_)) => TransferArchive::NoUpload,
            _ => TransferArchive::Waiting,
        })
    }

    /// Downloads the transfer archive, still encrypted.
    pub async fn download_transfer_archive(&self, cdn: u32, key: &str) -> Result<Vec<u8>, Error<S::Error>> {
        let path = format!("attachments/{}", url::form_urlencoded::byte_serialize(key.as_bytes()).collect::<String>());
        let response = self
            .unidentified_push_service()
            .request(Method::GET, Endpoint::cdn(cdn, path), HttpAuthOverride::Unidentified)?
            .send()
            .await
            .map_err(ServiceError::from)?
            .error_for_status()
            .map_err(ServiceError::from)?;
        Ok(response.bytes().await.map_err(ServiceError::from)?.to_vec())
    }
}

/// The distribution list Signal calls "My Story".
pub const MY_STORY_DISTRIBUTION_ID: &str = "00000000-0000-0000-0000-000000000000";
