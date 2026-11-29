-- Version 1. Every row belongs to an account and goes away with it.

CREATE TABLE accounts (
    id            TEXT PRIMARY KEY,
    service       TEXT NOT NULL,
    display_name  TEXT NOT NULL,
    handle        TEXT,
    state         TEXT NOT NULL,
    state_reason  TEXT,
    created_at_ms INTEGER NOT NULL
) STRICT;

CREATE TABLE conversations (
    account_id       TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    remote_id        TEXT NOT NULL,
    kind             TEXT NOT NULL,
    title            TEXT,
    last_activity_ms INTEGER NOT NULL DEFAULT 0,
    unread_count     INTEGER NOT NULL DEFAULT 0,
    muted            INTEGER NOT NULL DEFAULT 0,
    pinned           INTEGER NOT NULL DEFAULT 0,
    archived         INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (account_id, remote_id)
) STRICT;

CREATE INDEX conversations_activity ON conversations(archived, pinned DESC, last_activity_ms DESC);

CREATE TABLE participants (
    account_id             TEXT NOT NULL,
    conversation_remote_id TEXT NOT NULL,
    remote_id              TEXT NOT NULL,
    display_name           TEXT,
    handle                 TEXT,
    position               INTEGER NOT NULL,
    PRIMARY KEY (account_id, conversation_remote_id, remote_id),
    FOREIGN KEY (account_id, conversation_remote_id)
        REFERENCES conversations(account_id, remote_id) ON DELETE CASCADE
) STRICT;

CREATE TABLE messages (
    id                     TEXT PRIMARY KEY,
    account_id             TEXT NOT NULL,
    conversation_remote_id TEXT NOT NULL,
    remote_id              TEXT,
    -- NULL for the account's own messages.
    sender_remote_id       TEXT,
    sent_at_ms             INTEGER NOT NULL,
    body_kind              TEXT NOT NULL,
    body_text              TEXT,
    preview                TEXT NOT NULL,
    state                  TEXT NOT NULL,
    state_reason           TEXT,
    FOREIGN KEY (account_id, conversation_remote_id)
        REFERENCES conversations(account_id, remote_id) ON DELETE CASCADE
) STRICT;

-- A service id identifies one message per account: it is how echoes and re-imports
-- are recognized.
CREATE UNIQUE INDEX messages_remote ON messages(account_id, remote_id) WHERE remote_id IS NOT NULL;
CREATE INDEX messages_timeline ON messages(account_id, conversation_remote_id, sent_at_ms DESC, id DESC);

CREATE TABLE attachments (
    message_id  TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    position    INTEGER NOT NULL,
    mime_type   TEXT NOT NULL,
    file_name   TEXT,
    size_bytes  INTEGER,
    width       INTEGER,
    height      INTEGER,
    duration_ms INTEGER,
    local_uri   TEXT,
    remote_ref  TEXT,
    PRIMARY KEY (message_id, position)
) STRICT;

-- Position of each synchronized stream, committed with the changes it covers.
CREATE TABLE sync_cursors (
    account_id    TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    stream        TEXT NOT NULL,
    generation    INTEGER NOT NULL,
    sequence      INTEGER NOT NULL,
    updated_at_ms INTEGER NOT NULL,
    PRIMARY KEY (account_id, stream)
) STRICT;
