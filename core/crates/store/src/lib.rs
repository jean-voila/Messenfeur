//! Encrypted storage for everything Messenfeur keeps on the device.
//!
//! The database is a SQLCipher file. The platform creates a random 256-bit key, protects it
//! with the Android Keystore or the iOS Keychain, and passes the raw key when opening the
//! store; the key never touches the disk unprotected. A wrong key fails at open time.

mod rows;

use messenfeur_model::{
    Account, AccountId, ContentKind, Conversation, ConversationKey, ConversationLook, InboxFilter, Message, MessageBody, MessageId,
    MessageState, Sender, Space,
};
use rusqlite::{Connection, OptionalExtension, params};
use std::path::Path;
use zeroize::Zeroizing;

pub use rows::{ConversationSummary, LastMessage};

/// Where a media reference is stored, from [`Store::attachment_owner`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AttachmentOwner {
    pub conversation_remote_id: String,
    pub message_remote_id: Option<String>,
    pub position: usize,
    pub preview: bool,
}

const SCHEMA_VERSION: i64 = 16;

#[derive(Debug, thiserror::Error)]
pub enum StoreError {
    #[error("the database key is wrong or the file is not a Messenfeur database")]
    WrongKey,
    #[error("the database was written by a newer version of Messenfeur (schema {0})")]
    NewerSchema(i64),
    #[error("not found: {0}")]
    NotFound(String),
    #[error("stored data is invalid: {0}")]
    Corrupt(String),
    #[error("invalid value: {0}")]
    Invalid(&'static str),
    #[error(transparent)]
    Sqlite(#[from] rusqlite::Error),
}

pub type Result<T> = std::result::Result<T, StoreError>;

/// What happened to a message offered to [`Store::insert_message`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InsertOutcome {
    Inserted,
    /// A message with the same service id is already stored, under this local id.
    AlreadyKnown(MessageId),
}

pub struct Store {
    connection: Connection,
}

impl Store {
    /// Opens or creates the database at `path` with a 32-byte key.
    pub fn open(path: &Path, key: &[u8; 32]) -> Result<Store> {
        Store::setup(Connection::open(path)?, key)
    }

    /// An encrypted database that lives in memory, for tests and previews.
    pub fn open_in_memory(key: &[u8; 32]) -> Result<Store> {
        Store::setup(Connection::open_in_memory()?, key)
    }

    fn setup(connection: Connection, key: &[u8; 32]) -> Result<Store> {
        let hex = Zeroizing::new(key.iter().map(|byte| format!("{byte:02x}")).collect::<String>());
        let pragma = Zeroizing::new(format!("PRAGMA key = \"x'{}'\";", hex.as_str()));
        connection.execute_batch(&pragma)?;
        // The first read fails if the key does not decrypt the file.
        connection
            .query_row("SELECT count(*) FROM sqlite_master", [], |row| row.get::<_, i64>(0))
            .map_err(|_| StoreError::WrongKey)?;
        connection.execute_batch(
            "PRAGMA foreign_keys = ON;
             PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA secure_delete = ON;",
        )?;
        let mut store = Store { connection };
        store.migrate()?;
        Ok(store)
    }

    fn migrate(&mut self) -> Result<()> {
        let version: i64 = self.connection.query_row("PRAGMA user_version", [], |row| row.get(0))?;
        if version > SCHEMA_VERSION {
            return Err(StoreError::NewerSchema(version));
        }
        let migrations: [(i64, &str); 16] = [
            (1, include_str!("schema.sql")),
            (2, include_str!("schema_v2.sql")),
            (3, include_str!("schema_v3.sql")),
            (4, include_str!("schema_v4.sql")),
            (5, include_str!("schema_v5.sql")),
            (6, include_str!("schema_v6.sql")),
            (7, include_str!("schema_v7.sql")),
            (8, include_str!("schema_v8.sql")),
            (9, include_str!("schema_v9.sql")),
            (10, include_str!("schema_v10.sql")),
            (11, include_str!("schema_v11.sql")),
            (12, include_str!("schema_v12.sql")),
            (13, include_str!("schema_v13.sql")),
            (14, include_str!("schema_v14.sql")),
            (15, include_str!("schema_v15.sql")),
            (16, include_str!("schema_v16.sql")),
        ];
        for (target, sql) in migrations {
            if version < target {
                let tx = self.connection.transaction()?;
                tx.execute_batch(sql)?;
                tx.execute_batch(&format!("PRAGMA user_version = {target}"))?;
                tx.commit()?;
            }
        }
        Ok(())
    }

    /// Runs `work` in one transaction: either every change is stored or none is.
    pub fn transaction<T>(&mut self, work: impl FnOnce(&Store) -> Result<T>) -> Result<T> {
        self.connection.execute_batch("BEGIN IMMEDIATE")?;
        match work(self) {
            Ok(value) => {
                self.connection.execute_batch("COMMIT")?;
                Ok(value)
            }
            Err(error) => {
                let _ = self.connection.execute_batch("ROLLBACK");
                Err(error)
            }
        }
    }

    // Accounts

    pub fn upsert_account(&self, account: &Account, now_ms: i64) -> Result<()> {
        let (state, reason) = rows::account_state_to_row(&account.state);
        self.connection.execute(
            "INSERT INTO accounts (id, service, display_name, handle, state, state_reason, created_at_ms)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT (id) DO UPDATE SET
                display_name = excluded.display_name,
                handle = excluded.handle,
                state = excluded.state,
                state_reason = excluded.state_reason",
            params![
                account.id.to_string(),
                account.service.code(),
                account.display_name,
                account.handle,
                state,
                reason,
                now_ms
            ],
        )?;
        Ok(())
    }

    pub fn accounts(&self) -> Result<Vec<Account>> {
        let mut statement = self.connection.prepare(
            "SELECT id, display_name, handle, state, state_reason FROM accounts ORDER BY created_at_ms, id",
        )?;
        let rows = statement.query_map([], rows::account_from_row)?;
        rows.map(|row| row?).collect()
    }

    pub fn account(&self, id: &AccountId) -> Result<Option<Account>> {
        self.connection
            .query_row(
                "SELECT id, display_name, handle, state, state_reason FROM accounts WHERE id = ?1",
                [id.to_string()],
                rows::account_from_row,
            )
            .optional()?
            .transpose()
    }

    /// Removes the account and everything stored for it.
    pub fn remove_account(&self, id: &AccountId) -> Result<()> {
        let id = id.to_string();
        // Attachments and messages are not reachable through a single cascade.
        self.connection.execute(
            "DELETE FROM attachments WHERE message_id IN (SELECT id FROM messages WHERE account_id = ?1)",
            [&id],
        )?;
        self.connection.execute("DELETE FROM messages WHERE account_id = ?1", [&id])?;
        self.connection.execute("DELETE FROM participants WHERE account_id = ?1", [&id])?;
        self.connection.execute("DELETE FROM conversations WHERE account_id = ?1", [&id])?;
        self.connection.execute("DELETE FROM accounts WHERE id = ?1", [&id])?;
        Ok(())
    }

    // Conversations

    /// Stores the conversation's metadata and replaces its participant list. Unread count and
    /// activity are only moved forward here; use the dedicated methods to lower them.
    pub fn upsert_conversation(&self, conversation: &Conversation) -> Result<()> {
        let key = &conversation.key;
        self.connection.execute(
            "INSERT INTO conversations
                (account_id, remote_id, kind, title, last_activity_ms, unread_count, muted, pinned, archived, request)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
             ON CONFLICT (account_id, remote_id) DO UPDATE SET
                kind = excluded.kind,
                title = excluded.title,
                last_activity_ms = max(conversations.last_activity_ms, excluded.last_activity_ms),
                unread_count = excluded.unread_count,
                muted = excluded.muted,
                pinned = excluded.pinned,
                archived = excluded.archived,
                request = excluded.request",
            params![
                key.account.to_string(),
                key.remote_id,
                rows::kind_to_row(conversation.kind),
                conversation.title,
                conversation.last_activity_ms,
                conversation.unread_count,
                conversation.muted,
                conversation.pinned,
                conversation.archived,
                conversation.request
            ],
        )?;
        self.connection.execute(
            "DELETE FROM participants WHERE account_id = ?1 AND conversation_remote_id = ?2",
            params![key.account.to_string(), key.remote_id],
        )?;
        let mut insert = self.connection.prepare_cached(
            "INSERT OR REPLACE INTO participants
                (account_id, conversation_remote_id, remote_id, display_name, handle, position, avatar_ref)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
        )?;
        for (position, participant) in conversation.participants.iter().enumerate() {
            insert.execute(params![
                key.account.to_string(),
                key.remote_id,
                participant.remote_id,
                participant.display_name,
                participant.handle,
                position as i64,
                participant.avatar_ref
            ])?;
        }
        Ok(())
    }

    pub fn conversation(&self, key: &ConversationKey) -> Result<Option<Conversation>> {
        let conversation = self
            .connection
            .query_row(
                "SELECT account_id, remote_id, kind, title, last_activity_ms, unread_count, muted, pinned, archived, request
                 FROM conversations WHERE account_id = ?1 AND remote_id = ?2",
                params![key.account.to_string(), key.remote_id],
                rows::conversation_from_row,
            )
            .optional()?
            .transpose()?;
        match conversation {
            Some(mut conversation) => {
                conversation.participants = self.participants(key)?;
                Ok(Some(conversation))
            }
            None => Ok(None),
        }
    }

    fn participants(&self, key: &ConversationKey) -> Result<Vec<messenfeur_model::Participant>> {
        let mut statement = self.connection.prepare_cached(
            "SELECT remote_id, display_name, handle, avatar_ref FROM participants
             WHERE account_id = ?1 AND conversation_remote_id = ?2 ORDER BY position",
        )?;
        let rows = statement.query_map(params![key.account.to_string(), key.remote_id], |row| {
            Ok(messenfeur_model::Participant {
                remote_id: row.get(0)?,
                display_name: row.get(1)?,
                handle: row.get(2)?,
                avatar_ref: row.get(3)?,
            })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// The unified inbox: pinned first, then by latest activity. `query` matches titles,
    /// participant names and handles, case-insensitively.
    /// The inbox, or the archive with `archived`. Message requests are listed apart.
    pub fn inbox(&self, filter: InboxFilter, query: Option<&str>, archived: bool) -> Result<Vec<ConversationSummary>> {
        self.list(filter, query, archived, false, None)
    }

    /// The inbox of one space.
    pub fn space_inbox(&self, filter: InboxFilter, query: Option<&str>, archived: bool, space: &str) -> Result<Vec<ConversationSummary>> {
        self.list(filter, query, archived, false, Some(space))
    }

    /// Message requests, newest first.
    pub fn message_requests(&self, filter: InboxFilter) -> Result<Vec<ConversationSummary>> {
        self.list(filter, None, false, true, None)
    }

    /// Moves a message request to the inbox once the account accepted it.
    pub fn accept_request(&self, key: &ConversationKey) -> Result<()> {
        self.connection.execute(
            "UPDATE conversations SET request = 0, accepted = 1 WHERE account_id = ?1 AND remote_id = ?2",
            params![key.account.to_string(), key.remote_id],
        )?;
        Ok(())
    }

    /// Makes a conversation a message request, unless the account accepted it or wrote in it.
    /// Returns whether it is one now.
    pub fn mark_request(&self, key: &ConversationKey) -> Result<bool> {
        Ok(self.connection.execute(
            "UPDATE conversations SET request = 1
             WHERE account_id = ?1 AND remote_id = ?2 AND accepted = 0 AND request = 0
               AND NOT EXISTS (SELECT 1 FROM messages m WHERE m.account_id = ?1 AND m.conversation_remote_id = ?2
                               AND m.sender_remote_id IS NULL)",
            params![key.account.to_string(), key.remote_id],
        )? > 0)
    }

    fn list(
        &self,
        filter: InboxFilter,
        query: Option<&str>,
        archived: bool,
        requests: bool,
        space: Option<&str>,
    ) -> Result<Vec<ConversationSummary>> {
        let service = match filter {
            InboxFilter::All => None,
            InboxFilter::Only(service) => Some(service.code()),
        };
        let pattern = query
            .map(str::trim)
            .filter(|query| !query.is_empty())
            .map(|query| format!("%{}%", query.replace('\\', "\\\\").replace('%', "\\%").replace('_', "\\_")));
        let mut statement = self.connection.prepare_cached(
            "SELECT c.account_id, c.remote_id, c.kind, c.title, c.last_activity_ms, c.unread_count,
                    c.muted, c.pinned, c.archived,
                    m.preview, m.sender_remote_id, m.state, m.state_reason, m.sent_at_ms, m.preview_kind, c.request AS request,
                    c.space_id
             FROM conversations c
             JOIN accounts a ON a.id = c.account_id
             LEFT JOIN messages m ON m.id = (
                 SELECT id FROM messages
                 WHERE account_id = c.account_id AND conversation_remote_id = c.remote_id
                 ORDER BY sent_at_ms DESC, id DESC LIMIT 1)
             WHERE c.archived = ?1 AND c.request = ?4
               AND (?2 IS NULL OR a.service = ?2)
               AND (?5 IS NULL OR c.space_id = ?5)
               AND (?3 IS NULL
                    OR c.title LIKE ?3 ESCAPE '\\'
                    OR EXISTS (SELECT 1 FROM participants p
                               WHERE p.account_id = c.account_id AND p.conversation_remote_id = c.remote_id
                                 AND (p.display_name LIKE ?3 ESCAPE '\\' OR p.handle LIKE ?3 ESCAPE '\\'
                                      OR p.remote_id LIKE ?3 ESCAPE '\\')))
             ORDER BY c.pinned DESC, c.last_activity_ms DESC",
        )?;
        let summaries = statement
            .query_map(params![archived, service, pattern, requests, space], rows::summary_from_row)?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        summaries
            .into_iter()
            .map(|summary| {
                let mut summary = summary?;
                summary.conversation.participants = self.participants(&summary.conversation.key)?;
                Ok(summary)
            })
            .collect()
    }

    pub fn set_unread_count(&self, key: &ConversationKey, count: u32) -> Result<()> {
        self.connection.execute(
            "UPDATE conversations SET unread_count = ?3 WHERE account_id = ?1 AND remote_id = ?2",
            params![key.account.to_string(), key.remote_id, count],
        )?;
        Ok(())
    }

    pub fn increment_unread(&self, key: &ConversationKey) -> Result<()> {
        self.connection.execute(
            "UPDATE conversations SET unread_count = unread_count + 1 WHERE account_id = ?1 AND remote_id = ?2",
            params![key.account.to_string(), key.remote_id],
        )?;
        Ok(())
    }

    pub fn set_flags(&self, key: &ConversationKey, pinned: bool, muted: bool, archived: bool) -> Result<()> {
        self.connection.execute(
            "UPDATE conversations SET pinned = ?3, muted = ?4, archived = ?5 WHERE account_id = ?1 AND remote_id = ?2",
            params![key.account.to_string(), key.remote_id, pinned, muted, archived],
        )?;
        Ok(())
    }

    // Spaces

    /// Spaces in the person's order.
    pub fn spaces(&self) -> Result<Vec<Space>> {
        let mut statement = self.connection.prepare_cached("SELECT id, name, symbol, color FROM spaces ORDER BY position, rowid")?;
        let rows = statement.query_map([], |row| {
            Ok(Space { id: row.get(0)?, name: row.get(1)?, symbol: row.get(2)?, color: row.get::<_, i64>(3)? as u32 })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Adds a space at the end, or updates one with the same id.
    pub fn upsert_space(&self, space: &Space) -> Result<()> {
        if space.name.trim().is_empty() {
            return Err(StoreError::Invalid("a space needs a name"));
        }
        self.connection.execute(
            "INSERT INTO spaces (id, name, symbol, color, position)
             VALUES (?1, ?2, ?3, ?4, (SELECT coalesce(max(position), -1) + 1 FROM spaces))
             ON CONFLICT (id) DO UPDATE SET name = excluded.name, symbol = excluded.symbol, color = excluded.color",
            params![space.id, space.name.trim(), space.symbol, i64::from(space.color)],
        )?;
        Ok(())
    }

    /// Deletes a space; its conversations go back to the inbox only.
    pub fn delete_space(&self, id: &str) -> Result<()> {
        self.connection.execute("UPDATE conversations SET space_id = NULL WHERE space_id = ?1", [id])?;
        self.connection.execute("DELETE FROM spaces WHERE id = ?1", [id])?;
        Ok(())
    }

    /// Puts the spaces in this order; ids not listed keep their place after them.
    pub fn order_spaces(&self, ids: &[String]) -> Result<()> {
        for (position, id) in ids.iter().enumerate() {
            self.connection.execute("UPDATE spaces SET position = ?2 WHERE id = ?1", params![id, position as i64])?;
        }
        Ok(())
    }

    /// Moves a conversation into a space, or out of every space with `None`.
    pub fn set_conversation_space(&self, key: &ConversationKey, space: Option<&str>) -> Result<()> {
        let changed = self.connection.execute(
            "UPDATE conversations SET space_id = ?3 WHERE account_id = ?1 AND remote_id = ?2",
            params![key.account.to_string(), key.remote_id, space],
        )?;
        if changed == 0 {
            return Err(StoreError::NotFound(format!("conversation {}", key.remote_id)));
        }
        Ok(())
    }

    /// The space a conversation is in.
    pub fn conversation_space(&self, key: &ConversationKey) -> Result<Option<String>> {
        Ok(self
            .connection
            .query_row(
                "SELECT space_id FROM conversations WHERE account_id = ?1 AND remote_id = ?2",
                params![key.account.to_string(), key.remote_id],
                |row| row.get(0),
            )
            .optional()?
            .flatten())
    }

    /// Unread conversations of each space, by space id.
    pub fn space_unread(&self) -> Result<std::collections::HashMap<String, u32>> {
        let mut statement = self.connection.prepare_cached(
            "SELECT space_id, count(*) FROM conversations
             WHERE space_id IS NOT NULL AND unread_count > 0 AND archived = 0 AND request = 0 GROUP BY space_id",
        )?;
        let rows = statement.query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, i64>(1)? as u32)))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    // Looks

    pub fn look(&self, key: &ConversationKey) -> Result<ConversationLook> {
        Ok(self
            .connection
            .query_row(
                "SELECT theme, palette, wallpaper, service_theme, service_checked_ms, dim FROM conversation_looks
                 WHERE account_id = ?1 AND conversation_remote_id = ?2",
                params![key.account.to_string(), key.remote_id],
                |row| {
                    Ok(ConversationLook {
                        theme: row.get(0)?,
                        palette: row.get(1)?,
                        wallpaper: row.get(2)?,
                        service_theme: row.get(3)?,
                        service_checked_ms: row.get(4)?,
                        dim: row.get(5)?,
                    })
                },
            )
            .optional()?
            .unwrap_or_default())
    }

    /// Stores this device's choices for a conversation. Photos no conversation uses any more
    /// are deleted.
    pub fn set_local_look(&self, key: &ConversationKey, theme: Option<&str>, palette: Option<&str>, wallpaper: Option<&str>) -> Result<()> {
        self.connection.execute(
            "INSERT INTO conversation_looks (account_id, conversation_remote_id, theme, palette, wallpaper)
             SELECT ?1, ?2, ?3, ?4, ?5 WHERE EXISTS (SELECT 1 FROM conversations WHERE account_id = ?1 AND remote_id = ?2)
             ON CONFLICT (account_id, conversation_remote_id) DO UPDATE SET
                theme = excluded.theme, palette = excluded.palette, wallpaper = excluded.wallpaper",
            params![key.account.to_string(), key.remote_id, theme, palette, wallpaper],
        )?;
        self.connection.execute(
            "DELETE FROM wallpaper_images WHERE id LIKE 'photo:%'
               AND id NOT IN (SELECT wallpaper FROM conversation_looks WHERE wallpaper IS NOT NULL)",
            [],
        )?;
        Ok(())
    }

    /// Dims the conversation's wallpaper behind the messages, or not.
    pub fn set_look_dim(&self, key: &ConversationKey, dim: bool) -> Result<()> {
        self.connection.execute(
            "INSERT INTO conversation_looks (account_id, conversation_remote_id, dim)
             SELECT ?1, ?2, ?3 WHERE EXISTS (SELECT 1 FROM conversations WHERE account_id = ?1 AND remote_id = ?2)
             ON CONFLICT (account_id, conversation_remote_id) DO UPDATE SET dim = excluded.dim",
            params![key.account.to_string(), key.remote_id, dim],
        )?;
        Ok(())
    }

    /// Stores the theme the service shows in a conversation (`None` for its default), and
    /// when it was read.
    pub fn set_service_theme(&self, key: &ConversationKey, theme: Option<&str>, checked_ms: i64) -> Result<bool> {
        let before = self.look(key)?.service_theme;
        self.connection.execute(
            "INSERT INTO conversation_looks (account_id, conversation_remote_id, service_theme, service_checked_ms)
             SELECT ?1, ?2, ?3, ?4 WHERE EXISTS (SELECT 1 FROM conversations WHERE account_id = ?1 AND remote_id = ?2)
             ON CONFLICT (account_id, conversation_remote_id) DO UPDATE SET
                service_theme = excluded.service_theme, service_checked_ms = excluded.service_checked_ms",
            params![key.account.to_string(), key.remote_id, theme, checked_ms],
        )?;
        Ok(before.as_deref() != theme)
    }

    /// Notes that the service's theme is being read, so it is not asked again soon.
    pub fn mark_service_theme_checked(&self, key: &ConversationKey, checked_ms: i64) -> Result<()> {
        self.connection.execute(
            "INSERT INTO conversation_looks (account_id, conversation_remote_id, service_checked_ms)
             SELECT ?1, ?2, ?3 WHERE EXISTS (SELECT 1 FROM conversations WHERE account_id = ?1 AND remote_id = ?2)
             ON CONFLICT (account_id, conversation_remote_id) DO UPDATE SET service_checked_ms = excluded.service_checked_ms",
            params![key.account.to_string(), key.remote_id, checked_ms],
        )?;
        Ok(())
    }

    /// A service's theme catalog (JSON) and when it was loaded.
    pub fn service_catalog(&self, service: &str) -> Result<Option<(String, i64)>> {
        Ok(self
            .connection
            .query_row("SELECT catalog, updated_ms FROM service_themes WHERE service = ?1", [service], |row| {
                Ok((row.get(0)?, row.get(1)?))
            })
            .optional()?)
    }

    pub fn set_service_catalog(&self, service: &str, catalog: &str, updated_ms: i64) -> Result<()> {
        self.connection.execute(
            "INSERT INTO service_themes (service, catalog, updated_ms) VALUES (?1, ?2, ?3)
             ON CONFLICT (service) DO UPDATE SET catalog = excluded.catalog, updated_ms = excluded.updated_ms",
            params![service, catalog, updated_ms],
        )?;
        Ok(())
    }

    /// Keeps a wallpaper picture (a photo of the person, or a theme background).
    pub fn put_wallpaper_image(&self, id: &str, mime: &str, data: &[u8], now_ms: i64) -> Result<()> {
        self.connection.execute(
            "INSERT OR REPLACE INTO wallpaper_images (id, mime, data, created_ms) VALUES (?1, ?2, ?3, ?4)",
            params![id, mime, data, now_ms],
        )?;
        Ok(())
    }

    pub fn wallpaper_image(&self, id: &str) -> Result<Option<Vec<u8>>> {
        Ok(self
            .connection
            .query_row("SELECT data FROM wallpaper_images WHERE id = ?1", [id], |row| row.get(0))
            .optional()?)
    }

    pub fn has_wallpaper_image(&self, id: &str) -> Result<bool> {
        Ok(self.connection.query_row("SELECT EXISTS (SELECT 1 FROM wallpaper_images WHERE id = ?1)", [id], |row| row.get(0))?)
    }

    // Messages

    /// Stores a message unless its service id is already known, and moves the conversation's
    /// activity forward. The conversation must exist.
    pub fn insert_message(&self, message: &Message) -> Result<InsertOutcome> {
        let account = message.conversation.account.to_string();
        if message.remote_id.as_deref() == Some("") {
            // An empty service id would match every other message without one.
            return Err(StoreError::Invalid("empty service id"));
        }
        if let Some(remote_id) = &message.remote_id {
            let known: Option<String> = self
                .connection
                .query_row(
                    "SELECT id FROM messages WHERE account_id = ?1 AND remote_id = ?2",
                    params![account, remote_id],
                    |row| row.get(0),
                )
                .optional()?;
            if let Some(id) = known {
                return Ok(InsertOutcome::AlreadyKnown(MessageId(id)));
            }
        }
        let (body_kind, body_text) = rows::body_to_row(&message.body);
        let (state, reason) = rows::state_to_row(&message.state);
        let preview = message.body.preview();
        let sender = match &message.sender {
            Sender::Me => None,
            Sender::Participant(id) => Some(id.as_str()),
        };
        self.connection.execute(
            "INSERT INTO messages
                (id, account_id, conversation_remote_id, remote_id, sender_remote_id, sent_at_ms,
                 body_kind, body_text, preview, preview_kind, state, state_reason, reply_to_remote_id)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
            params![
                message.id.as_str(),
                account,
                message.conversation.remote_id,
                message.remote_id,
                sender,
                message.sent_at_ms,
                body_kind,
                body_text,
                preview.text,
                preview.kind.code(),
                state,
                reason,
                message.reply_to
            ],
        )?;
        self.insert_attachments(&message.id, &message.body)?;
        self.replace_reactions(&message.id, &message.reactions)?;
        self.connection.execute(
            "UPDATE conversations SET last_activity_ms = max(last_activity_ms, ?3)
             WHERE account_id = ?1 AND remote_id = ?2",
            params![account, message.conversation.remote_id, message.sent_at_ms],
        )?;
        Ok(InsertOutcome::Inserted)
    }

    /// Replaces the content, reply and reactions of a stored message with what the service now
    /// says, when they differ. Returns whether anything changed.
    pub fn refresh_message(&self, id: &MessageId, from_service: &Message) -> Result<bool> {
        let Some(current) = self.message(id)? else {
            return Ok(false);
        };
        let mut changed = false;
        let merged = from_service.body.clone().merged_with_local(&current.body);
        if current.body != merged || current.reply_to != from_service.reply_to {
            let body = &merged;
            let (body_kind, body_text) = rows::body_to_row(body);
            let preview = body.preview();
            self.connection.execute(
                "UPDATE messages SET body_kind = ?2, body_text = ?3, preview = ?4, preview_kind = ?5, reply_to_remote_id = ?6
                 WHERE id = ?1",
                params![id.as_str(), body_kind, body_text, preview.text, preview.kind.code(), from_service.reply_to],
            )?;
            self.connection.execute("DELETE FROM attachments WHERE message_id = ?1", [id.as_str()])?;
            self.insert_attachments(id, body)?;
            changed = true;
        }
        if current.reactions != from_service.reactions {
            self.replace_reactions(id, &from_service.reactions)?;
            changed = true;
        }
        Ok(changed)
    }

    /// Sets or, with `None`, removes one person's reaction to the message with this service
    /// id. Returns the conversation when the message is stored.
    pub fn set_reaction(
        &self,
        account: &AccountId,
        message_remote_id: &str,
        sender: &Sender,
        emoji: Option<&str>,
    ) -> Result<Option<ConversationKey>> {
        let Some(message) = self.message_by_remote_id(account, message_remote_id)? else {
            return Ok(None);
        };
        let sender = rows::reaction_sender_to_row(sender);
        match emoji {
            Some(emoji) => self.connection.execute(
                "INSERT INTO reactions (message_id, sender_remote_id, emoji) VALUES (?1, ?2, ?3)
                 ON CONFLICT (message_id, sender_remote_id) DO UPDATE SET emoji = excluded.emoji",
                params![message.id.as_str(), sender, emoji],
            )?,
            None => self.connection.execute(
                "DELETE FROM reactions WHERE message_id = ?1 AND sender_remote_id = ?2",
                params![message.id.as_str(), sender],
            )?,
        };
        Ok(Some(message.conversation))
    }

    fn replace_reactions(&self, id: &MessageId, reactions: &[messenfeur_model::Reaction]) -> Result<()> {
        self.connection.execute("DELETE FROM reactions WHERE message_id = ?1", [id.as_str()])?;
        let mut insert = self.connection.prepare_cached(
            "INSERT OR REPLACE INTO reactions (message_id, sender_remote_id, emoji) VALUES (?1, ?2, ?3)",
        )?;
        for reaction in reactions {
            insert.execute(params![id.as_str(), rows::reaction_sender_to_row(&reaction.sender), reaction.emoji])?;
        }
        Ok(())
    }

    fn insert_attachments(&self, id: &MessageId, body: &MessageBody) -> Result<()> {
        let attachments = match body {
            MessageBody::Media { attachments, .. } => attachments.as_slice(),
            MessageBody::Ephemeral { media: Some(media), .. } => std::slice::from_ref(media),
            _ => return Ok(()),
        };
        let mut insert = self.connection.prepare_cached(
            "INSERT INTO attachments
                (message_id, position, mime_type, file_name, size_bytes, width, height, duration_ms,
                 local_uri, remote_ref, preview_ref, kind)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
        )?;
        for (position, attachment) in attachments.iter().enumerate() {
            insert.execute(params![
                id.as_str(),
                position as i64,
                attachment.mime_type,
                attachment.file_name,
                attachment.size_bytes.map(|size| size as i64),
                attachment.width,
                attachment.height,
                attachment.duration_ms.map(|duration| duration as i64),
                attachment.local_uri,
                attachment.remote_ref,
                attachment.preview_ref,
                attachment.kind.code()
            ])?;
        }
        Ok(())
    }

    pub fn message(&self, id: &MessageId) -> Result<Option<Message>> {
        let message = self
            .connection
            .query_row(
                &format!("{} WHERE id = ?1", rows::MESSAGE_SELECT),
                [id.as_str()],
                rows::message_from_row,
            )
            .optional()?
            .transpose()?;
        match message {
            Some(message) => Ok(Some(self.with_attachments(message)?)),
            None => Ok(None),
        }
    }

    /// Where a media reference of this account is stored: the message's conversation and service
    /// id, the attachment's position, and whether it is the attachment's preview.
    pub fn attachment_owner(&self, account: &AccountId, reference: &str) -> Result<Option<AttachmentOwner>> {
        Ok(self
            .connection
            .query_row(
                "SELECT m.conversation_remote_id, m.remote_id, a.position, a.preview_ref = ?2
                 FROM attachments a JOIN messages m ON m.id = a.message_id
                 WHERE m.account_id = ?1 AND (a.remote_ref = ?2 OR a.preview_ref = ?2)
                 LIMIT 1",
                params![account.to_string(), reference],
                |row| {
                    Ok(AttachmentOwner {
                        conversation_remote_id: row.get(0)?,
                        message_remote_id: row.get(1)?,
                        position: row.get::<_, i64>(2)? as usize,
                        preview: row.get(3)?,
                    })
                },
            )
            .optional()?)
    }

    /// Replaces a media reference the service no longer knows by the one it gives now.
    pub fn replace_attachment_reference(&self, old: &str, new: &str) -> Result<()> {
        self.connection.execute(
            "UPDATE attachments SET
                 remote_ref = CASE WHEN remote_ref = ?1 THEN ?2 ELSE remote_ref END,
                 preview_ref = CASE WHEN preview_ref = ?1 THEN ?2 ELSE preview_ref END
             WHERE remote_ref = ?1 OR preview_ref = ?1",
            params![old, new],
        )?;
        Ok(())
    }

    pub fn message_by_remote_id(&self, account: &AccountId, remote_id: &str) -> Result<Option<Message>> {
        let id: Option<String> = self
            .connection
            .query_row(
                "SELECT id FROM messages WHERE account_id = ?1 AND remote_id = ?2
                 UNION ALL SELECT message_id FROM message_aliases WHERE account_id = ?1 AND remote_id = ?2
                 LIMIT 1",
                params![account.to_string(), remote_id],
                |row| row.get(0),
            )
            .optional()?;
        match id {
            Some(id) => self.message(&MessageId(id)),
            None => Ok(None),
        }
    }

    /// Messages of a conversation carrying attachments of these kinds, newest first: the
    /// shared media and links of the conversation's details.
    pub fn messages_with(&self, key: &ConversationKey, kinds: &[ContentKind], limit: u32) -> Result<Vec<Message>> {
        let codes: Vec<&str> = kinds.iter().map(|kind| kind.code()).collect();
        let placeholders = (0..codes.len()).map(|i| format!("?{}", i + 4)).collect::<Vec<_>>().join(", ");
        let sql = format!(
            "{} WHERE account_id = ?1 AND conversation_remote_id = ?2 AND id IN
                (SELECT message_id FROM attachments WHERE kind IN ({placeholders}))
             ORDER BY sent_at_ms DESC, id DESC LIMIT ?3",
            rows::MESSAGE_SELECT
        );
        let mut values: Vec<Box<dyn rusqlite::ToSql>> =
            vec![Box::new(key.account.to_string()), Box::new(key.remote_id.clone()), Box::new(limit)];
        values.extend(codes.into_iter().map(|code| Box::new(code) as Box<dyn rusqlite::ToSql>));
        let mut statement = self.connection.prepare(&sql)?;
        let messages = statement
            .query_map(rusqlite::params_from_iter(values.iter().map(|value| value.as_ref())), rows::message_from_row)?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        messages.into_iter().map(|message| self.with_attachments(message?)).collect()
    }

    /// The latest distinct attachments of this kind in all of an account's conversations,
    /// newest first: the stickers it recently sent or received.
    pub fn recent_attachments(&self, account: &AccountId, kind: ContentKind, limit: u32) -> Result<Vec<messenfeur_model::Attachment>> {
        let mut statement = self.connection.prepare(
            "SELECT a.mime_type, a.file_name, a.size_bytes, a.width, a.height, a.duration_ms, a.local_uri, a.remote_ref, a.preview_ref, a.kind
             FROM attachments a JOIN messages m ON m.id = a.message_id
             WHERE m.account_id = ?1 AND a.kind = ?2 AND a.remote_ref IS NOT NULL
             ORDER BY m.sent_at_ms DESC LIMIT ?3",
        )?;
        let rows = statement
            .query_map(rusqlite::params![account.to_string(), kind.code(), limit * 4], rows::attachment_from_row)?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        let mut seen = std::collections::HashSet::new();
        Ok(rows
            .into_iter()
            .filter(|attachment| seen.insert(attachment.preview_ref.clone().or(attachment.remote_ref.clone())))
            .take(limit as usize)
            .collect())
    }

    /// A page of the conversation, newest first. Pass the oldest message of the previous page
    /// as `before` to continue.
    pub fn messages(&self, key: &ConversationKey, before: Option<&MessageId>, limit: u32) -> Result<Vec<Message>> {
        let anchor: Option<(i64, String)> = match before {
            Some(id) => self
                .connection
                .query_row("SELECT sent_at_ms, id FROM messages WHERE id = ?1", [id.as_str()], |row| {
                    Ok((row.get(0)?, row.get(1)?))
                })
                .optional()?,
            None => None,
        };
        let (anchor_time, anchor_id) = match anchor {
            Some((time, id)) => (Some(time), Some(id)),
            None => (None, None),
        };
        let mut statement = self.connection.prepare_cached(&format!(
            "{} WHERE account_id = ?1 AND conversation_remote_id = ?2
               AND (?3 IS NULL OR sent_at_ms < ?3 OR (sent_at_ms = ?3 AND id < ?4))
             ORDER BY sent_at_ms DESC, id DESC LIMIT ?5",
            rows::MESSAGE_SELECT
        ))?;
        let messages = statement
            .query_map(
                params![key.account.to_string(), key.remote_id, anchor_time, anchor_id, limit],
                rows::message_from_row,
            )?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        messages.into_iter().map(|message| self.with_attachments(message?)).collect()
    }

    fn with_attachments(&self, mut message: Message) -> Result<Message> {
        let mut reactions = self.connection.prepare_cached(
            "SELECT sender_remote_id, emoji FROM reactions WHERE message_id = ?1 ORDER BY rowid",
        )?;
        message.reactions = reactions
            .query_map([message.id.as_str()], rows::reaction_from_row)?
            .collect::<rusqlite::Result<_>>()?;
        let stored = |connection: &Connection| -> Result<Vec<messenfeur_model::Attachment>> {
            let mut statement = connection.prepare_cached(
                "SELECT mime_type, file_name, size_bytes, width, height, duration_ms, local_uri, remote_ref, preview_ref, kind
                 FROM attachments WHERE message_id = ?1 ORDER BY position",
            )?;
            Ok(statement
                .query_map([message.id.as_str()], rows::attachment_from_row)?
                .collect::<rusqlite::Result<_>>()?)
        };
        match &mut message.body {
            MessageBody::Media { attachments, .. } => *attachments = stored(&self.connection)?,
            MessageBody::Ephemeral { media, .. } => *media = stored(&self.connection)?.into_iter().next(),
            _ => {}
        }
        Ok(message)
    }

    /// For each conversation of the account, the time of its latest message known to the
    /// service (sent or received), in milliseconds: what the transport need not fetch again.
    pub fn latest_service_message_times(&self, account: &AccountId) -> Result<std::collections::HashMap<String, i64>> {
        let mut statement = self.connection.prepare_cached(
            "SELECT conversation_remote_id, max(sent_at_ms) FROM messages
             WHERE account_id = ?1 AND remote_id IS NOT NULL GROUP BY conversation_remote_id",
        )?;
        let rows = statement.query_map([account.to_string()], |row| Ok((row.get::<_, String>(0)?, row.get::<_, i64>(1)?)))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Counts one opening of an ephemeral photo or video on this device and returns its media,
    /// or `None` when it can no longer be opened. Once no openings are left, the reference to
    /// the media is removed.
    pub fn open_ephemeral(&self, id: &MessageId) -> Result<Option<messenfeur_model::Attachment>> {
        let Some(message) = self.message(id)? else {
            return Err(StoreError::NotFound(id.0.clone()));
        };
        if !message.body.can_open_ephemeral() {
            return Ok(None);
        }
        let MessageBody::Ephemeral { video, view, media, views } = message.body else {
            return Ok(None);
        };
        let views = views + 1;
        let exhausted = view.allowed_views().is_some_and(|allowed| views >= allowed);
        let body = MessageBody::Ephemeral { video, view, media: if exhausted { None } else { media.clone() }, views };
        let (body_kind, body_text) = rows::body_to_row(&body);
        self.connection.execute(
            "UPDATE messages SET body_kind = ?2, body_text = ?3 WHERE id = ?1",
            params![id.as_str(), body_kind, body_text],
        )?;
        if exhausted {
            self.connection.execute("DELETE FROM attachments WHERE message_id = ?1", [id.as_str()])?;
        }
        Ok(media)
    }

    /// Closes an ephemeral photo or video another device of the account opened: its media is
    /// forgotten here too. Returns whether it changed.
    pub fn close_ephemeral(&self, id: &MessageId) -> Result<bool> {
        let Some(message) = self.message(id)? else { return Ok(false) };
        let MessageBody::Ephemeral { video, view, media: Some(_), views } = message.body else { return Ok(false) };
        let body = MessageBody::Ephemeral { video, view, media: None, views: views.max(1) };
        let (body_kind, body_text) = rows::body_to_row(&body);
        self.connection.execute(
            "UPDATE messages SET body_kind = ?2, body_text = ?3 WHERE id = ?1",
            params![id.as_str(), body_kind, body_text],
        )?;
        self.connection.execute("DELETE FROM attachments WHERE message_id = ?1", [id.as_str()])?;
        Ok(true)
    }

    /// Moves an outgoing message forward. A state that would move it backwards is ignored,
    /// except a failure while it was still on its way. Returns whether the state changed.
    pub fn update_message_state(&self, id: &MessageId, state: &MessageState) -> Result<bool> {
        let Some(current) = self.message(id)? else {
            return Err(StoreError::NotFound(id.0.clone()));
        };
        let allowed = match (&current.state, state) {
            (MessageState::Received, _) => false,
            (
                MessageState::Queued | MessageState::Sending | MessageState::Uncertain,
                MessageState::Failed { .. },
            ) => true,
            // Retrying a failed message.
            (MessageState::Failed { .. }, MessageState::Queued) => true,
            (current, next) => next.rank() > current.rank(),
        };
        if allowed {
            let (code, reason) = rows::state_to_row(state);
            self.connection.execute(
                "UPDATE messages SET state = ?2, state_reason = ?3 WHERE id = ?1",
                params![id.as_str(), code, reason],
            )?;
        }
        Ok(allowed)
    }

    /// Records the id the service gave an outgoing message. If a synchronization already
    /// imported the same service message as a separate row, that copy is removed: the local
    /// message, with its id and state, is the one kept.
    pub fn set_remote_id(&self, id: &MessageId, remote_id: &str) -> Result<()> {
        let account: Option<String> = self
            .connection
            .query_row("SELECT account_id FROM messages WHERE id = ?1", [id.as_str()], |row| row.get(0))
            .optional()?;
        let Some(account) = account else {
            return Err(StoreError::NotFound(id.0.clone()));
        };
        let duplicate: Option<String> = self
            .connection
            .query_row(
                "SELECT id FROM messages WHERE account_id = ?1 AND remote_id = ?2 AND id != ?3",
                params![account, remote_id, id.as_str()],
                |row| row.get(0),
            )
            .optional()?;
        if let Some(duplicate) = duplicate {
            self.delete_message(&MessageId(duplicate))?;
        }
        self.connection.execute(
            "UPDATE messages SET remote_id = ?2 WHERE id = ?1",
            params![id.as_str(), remote_id],
        )?;
        Ok(())
    }

    /// Replaces the time of a message with the one the service assigned.
    pub fn set_sent_at(&self, id: &MessageId, sent_at_ms: i64) -> Result<()> {
        self.connection.execute("UPDATE messages SET sent_at_ms = ?2 WHERE id = ?1", params![id.as_str(), sent_at_ms])?;
        self.connection.execute(
            "UPDATE conversations SET last_activity_ms = max(last_activity_ms, ?2)
             WHERE (account_id, remote_id) = (SELECT account_id, conversation_remote_id FROM messages WHERE id = ?1)",
            params![id.as_str(), sent_at_ms],
        )?;
        Ok(())
    }

    /// Outgoing messages that were not settled when the app stopped.
    pub fn pending_outgoing(&self) -> Result<Vec<Message>> {
        let mut statement = self.connection.prepare_cached(&format!(
            "{} WHERE sender_remote_id IS NULL AND state IN ('queued', 'sending', 'uncertain')
             ORDER BY sent_at_ms, id",
            rows::MESSAGE_SELECT
        ))?;
        let messages = statement.query_map([], rows::message_from_row)?.collect::<rusqlite::Result<Vec<_>>>()?;
        messages.into_iter().map(|message| self.with_attachments(message?)).collect()
    }

    pub fn delete_message(&self, id: &MessageId) -> Result<()> {
        self.connection.execute("DELETE FROM attachments WHERE message_id = ?1", [id.as_str()])?;
        self.connection.execute("DELETE FROM messages WHERE id = ?1", [id.as_str()])?;
        Ok(())
    }

    // Disappearing messages

    /// The timer applied to new messages of a conversation, 0 when they stay.
    pub fn disappearing(&self, key: &ConversationKey) -> Result<u32> {
        Ok(self
            .connection
            .query_row(
                "SELECT seconds FROM disappearing WHERE account_id = ?1 AND remote_id = ?2",
                params![key.account.to_string(), key.remote_id],
                |row| row.get::<_, i64>(0),
            )
            .optional()?
            .unwrap_or_default()
            .clamp(0, i64::from(u32::MAX)) as u32)
    }

    pub fn set_disappearing(&self, key: &ConversationKey, seconds: u32) -> Result<()> {
        if seconds == 0 {
            self.connection.execute(
                "DELETE FROM disappearing WHERE account_id = ?1 AND remote_id = ?2",
                params![key.account.to_string(), key.remote_id],
            )?;
        } else {
            self.connection.execute(
                "INSERT INTO disappearing (account_id, remote_id, seconds) VALUES (?1, ?2, ?3)
                 ON CONFLICT (account_id, remote_id) DO UPDATE SET seconds = excluded.seconds",
                params![key.account.to_string(), key.remote_id, i64::from(seconds)],
            )?;
        }
        Ok(())
    }

    /// Makes a message disappear `seconds` after `started_at_ms`, or after its countdown is
    /// started by [`Store::start_expirations`] when `None`.
    pub fn set_expiration(&self, id: &MessageId, seconds: u32, started_at_ms: Option<i64>) -> Result<()> {
        if seconds == 0 {
            return Ok(());
        }
        let expires = started_at_ms.map(|start| start + i64::from(seconds) * 1000);
        self.connection.execute(
            "INSERT INTO expirations (message_id, seconds, expires_at_ms) VALUES (?1, ?2, ?3)
             ON CONFLICT (message_id) DO NOTHING",
            params![id.as_str(), i64::from(seconds), expires],
        )?;
        Ok(())
    }

    /// Starts the countdown of the conversation's messages that wait for it (read now).
    pub fn start_expirations(&self, key: &ConversationKey, now_ms: i64) -> Result<usize> {
        Ok(self.connection.execute(
            "UPDATE expirations SET expires_at_ms = ?3 + seconds * 1000
             WHERE expires_at_ms IS NULL AND message_id IN
                 (SELECT id FROM messages WHERE account_id = ?1 AND conversation_remote_id = ?2)",
            params![key.account.to_string(), key.remote_id, now_ms],
        )?)
    }

    /// When the message disappears, if its countdown runs.
    /// Stores the waveform of the attachment at `position` of a message.
    pub fn set_waveform(&self, id: &MessageId, position: u32, levels: &[u8]) -> Result<()> {
        self.connection.execute(
            "INSERT INTO waveforms (message_id, position, levels) VALUES (?1, ?2, ?3)
             ON CONFLICT (message_id, position) DO UPDATE SET levels = excluded.levels",
            params![id.as_str(), position, levels],
        )?;
        Ok(())
    }

    /// The waveforms known for a message's attachments, by position.
    pub fn waveforms(&self, id: &MessageId) -> Result<Vec<(u32, Vec<u8>)>> {
        let mut statement = self
            .connection
            .prepare_cached("SELECT position, levels FROM waveforms WHERE message_id = ?1 ORDER BY position")?;
        let rows = statement.query_map([id.as_str()], |row| Ok((row.get(0)?, row.get(1)?)))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Replaces what a message says, keeping its attachments (a poll that ended, a call that
    /// was answered elsewhere).
    pub fn set_body(&self, id: &MessageId, body: &MessageBody) -> Result<()> {
        let (body_kind, body_text) = rows::body_to_row(body);
        let preview = body.preview();
        self.connection.execute(
            "UPDATE messages SET body_kind = ?2, body_text = ?3, preview = ?4, preview_kind = ?5 WHERE id = ?1",
            params![id.as_str(), body_kind, body_text, preview.text, preview.kind.code()],
        )?;
        Ok(())
    }

    /// Records a vote on a poll: the options a voter chose now, replacing their earlier vote
    /// unless `vote_count` is older. An empty list takes the vote back. Returns whether it
    /// changed anything.
    pub fn set_poll_vote(&self, id: &MessageId, voter: &Sender, options: &[u32], vote_count: u32) -> Result<bool> {
        let options = options.iter().map(u32::to_string).collect::<Vec<_>>().join(",");
        let changed = self.connection.execute(
            "INSERT INTO poll_votes (message_id, voter, options, vote_count) VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT (message_id, voter) DO UPDATE SET options = excluded.options, vote_count = excluded.vote_count
             WHERE excluded.vote_count >= poll_votes.vote_count",
            params![id.as_str(), rows::reaction_sender_to_row(voter), options, vote_count],
        )?;
        Ok(changed > 0)
    }

    /// The current votes on a poll: who chose which options, in the order they voted.
    pub fn poll_votes(&self, id: &MessageId) -> Result<Vec<(Sender, Vec<u32>, u32)>> {
        let mut statement = self
            .connection
            .prepare_cached("SELECT voter, options, vote_count FROM poll_votes WHERE message_id = ?1 ORDER BY rowid")?;
        let rows = statement.query_map([id.as_str()], |row| {
            let voter: String = row.get(0)?;
            let options: String = row.get(1)?;
            let count: u32 = row.get(2)?;
            Ok((
                if voter.is_empty() { Sender::Me } else { Sender::Participant(voter) },
                options.split(',').filter_map(|option| option.parse().ok()).collect(),
                count,
            ))
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn expires_at(&self, id: &MessageId) -> Result<Option<i64>> {
        Ok(self
            .connection
            .query_row("SELECT expires_at_ms FROM expirations WHERE message_id = ?1", [id.as_str()], |row| row.get(0))
            .optional()?
            .flatten())
    }

    /// Deletes the messages whose time is up and returns their conversations.
    pub fn delete_expired(&self, now_ms: i64) -> Result<Vec<ConversationKey>> {
        let mut statement = self.connection.prepare(
            "SELECT m.id, m.account_id, m.conversation_remote_id FROM expirations e JOIN messages m ON m.id = e.message_id
             WHERE e.expires_at_ms IS NOT NULL AND e.expires_at_ms <= ?1",
        )?;
        let due: Vec<(String, String, String)> = statement
            .query_map([now_ms], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)))?
            .collect::<std::result::Result<_, _>>()?;
        let mut conversations: Vec<ConversationKey> = Vec::new();
        for (id, account, remote_id) in due {
            self.delete_message(&MessageId(id))?;
            if let Some(account) = AccountId::parse(&account) {
                let key = ConversationKey::new(account, remote_id);
                if !conversations.contains(&key) {
                    conversations.push(key);
                }
            }
        }
        Ok(conversations)
    }

    // Secrets

    /// Replaces the secret state of an account (a session, keys). Encrypted with the rest of
    /// the database; never logged.
    pub fn set_secret(&self, account: &AccountId, value: &[u8], now_ms: i64) -> Result<()> {
        self.connection.execute(
            "INSERT INTO account_secrets (account_id, value, updated_at_ms) VALUES (?1, ?2, ?3)
             ON CONFLICT (account_id) DO UPDATE SET value = excluded.value, updated_at_ms = excluded.updated_at_ms",
            params![account.to_string(), value, now_ms],
        )?;
        Ok(())
    }

    pub fn secret(&self, account: &AccountId) -> Result<Option<Vec<u8>>> {
        Ok(self
            .connection
            .query_row("SELECT value FROM account_secrets WHERE account_id = ?1", [account.to_string()], |row| row.get(0))
            .optional()?)
    }

    pub fn delete_secret(&self, account: &AccountId) -> Result<()> {
        self.connection.execute("DELETE FROM account_secrets WHERE account_id = ?1", [account.to_string()])?;
        Ok(())
    }

    // Service-side changes

    /// Removes a conversation and its messages from this device.
    pub fn delete_conversation(&self, key: &ConversationKey) -> Result<()> {
        let account = key.account.to_string();
        self.connection.execute(
            "DELETE FROM attachments WHERE message_id IN
                (SELECT id FROM messages WHERE account_id = ?1 AND conversation_remote_id = ?2)",
            params![account, key.remote_id],
        )?;
        self.connection.execute(
            "DELETE FROM messages WHERE account_id = ?1 AND conversation_remote_id = ?2",
            params![account, key.remote_id],
        )?;
        self.connection.execute(
            "DELETE FROM participants WHERE account_id = ?1 AND conversation_remote_id = ?2",
            params![account, key.remote_id],
        )?;
        self.connection.execute(
            "DELETE FROM conversations WHERE account_id = ?1 AND remote_id = ?2",
            params![account, key.remote_id],
        )?;
        Ok(())
    }

    pub fn set_title(&self, key: &ConversationKey, title: Option<&str>) -> Result<()> {
        self.connection.execute(
            "UPDATE conversations SET title = ?3 WHERE account_id = ?1 AND remote_id = ?2",
            params![key.account.to_string(), key.remote_id, title],
        )?;
        Ok(())
    }

    /// Replaces the text of a message the service reports as edited.
    /// Records where a sent message's attachments were uploaded, in order. A picker's
    /// `content://` address is dropped then: its grant ends with the process, while the
    /// uploaded copy can be fetched again. The app's own files keep their path.
    pub fn set_uploaded_attachments(&self, id: &MessageId, references: &[String]) -> Result<()> {
        for (position, reference) in references.iter().enumerate() {
            self.connection.execute(
                "UPDATE attachments SET remote_ref = ?3,
                     local_uri = CASE WHEN local_uri LIKE 'content://%' THEN NULL ELSE local_uri END
                 WHERE message_id = ?1 AND position = ?2",
                params![id.as_str(), position as i64, reference],
            )?;
        }
        Ok(())
    }

    /// Records another id the service gives a stored message (an edited message's revision).
    pub fn add_remote_alias(&self, account: &AccountId, alias: &str, id: &MessageId) -> Result<()> {
        self.connection.execute(
            "INSERT OR REPLACE INTO message_aliases (account_id, remote_id, message_id) VALUES (?1, ?2, ?3)",
            params![account.to_string(), alias, id.as_str()],
        )?;
        Ok(())
    }

    pub fn edit_text(&self, account: &AccountId, remote_id: &str, text: &str) -> Result<Option<ConversationKey>> {
        let Some(message) = self.message_by_remote_id(account, remote_id)? else {
            return Ok(None);
        };
        let body = MessageBody::Text { text: text.to_owned() };
        self.connection.execute(
            "UPDATE messages SET body_kind = 'text', body_text = ?2, preview = ?3, preview_kind = 'text' WHERE id = ?1",
            params![message.id.as_str(), text, body.preview().text],
        )?;
        Ok(Some(message.conversation))
    }

    pub fn delete_by_remote_id(&self, account: &AccountId, remote_id: &str) -> Result<Option<ConversationKey>> {
        let Some(message) = self.message_by_remote_id(account, remote_id)? else {
            return Ok(None);
        };
        self.delete_message(&message.id)?;
        Ok(Some(message.conversation))
    }

    /// The other side read the conversation up to `timestamp_ms`: the account's own messages
    /// sent until then become read.
    pub fn mark_outgoing_read_until(&self, key: &ConversationKey, timestamp_ms: i64) -> Result<usize> {
        Ok(self.connection.execute(
            "UPDATE messages SET state = 'read', state_reason = NULL
             WHERE account_id = ?1 AND conversation_remote_id = ?2 AND sender_remote_id IS NULL
               AND sent_at_ms <= ?3 AND state IN ('sent', 'delivered')",
            params![key.account.to_string(), key.remote_id, timestamp_ms],
        )?)
    }

    // Synchronization cursors

    pub fn cursor(&self, account: &AccountId, stream: &str) -> Result<Option<(u64, i64)>> {
        Ok(self
            .connection
            .query_row(
                "SELECT generation, sequence FROM sync_cursors WHERE account_id = ?1 AND stream = ?2",
                params![account.to_string(), stream],
                |row| Ok((row.get::<_, i64>(0)? as u64, row.get(1)?)),
            )
            .optional()?)
    }

    pub fn set_cursor(&self, account: &AccountId, stream: &str, generation: u64, sequence: i64, now_ms: i64) -> Result<()> {
        self.connection.execute(
            "INSERT INTO sync_cursors (account_id, stream, generation, sequence, updated_at_ms)
             VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT (account_id, stream) DO UPDATE SET
                generation = excluded.generation, sequence = excluded.sequence, updated_at_ms = excluded.updated_at_ms",
            params![account.to_string(), stream, generation as i64, sequence, now_ms],
        )?;
        Ok(())
    }
}

#[cfg(test)]
mod tests;
