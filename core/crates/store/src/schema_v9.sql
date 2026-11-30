-- Version 9. Poll votes, one set per voter (the account's own with an empty voter), and the
-- stories shared with the account or by it, kept for a day.
CREATE TABLE poll_votes (
    message_id TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    voter      TEXT NOT NULL,
    -- Comma-separated option indexes; empty when the voter took their vote back.
    options    TEXT NOT NULL,
    -- Each new vote of a voter counts one more; an older one never replaces a newer one.
    vote_count INTEGER NOT NULL,
    PRIMARY KEY (message_id, voter)
) STRICT;

CREATE TABLE stories (
    account_id     TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    remote_id      TEXT NOT NULL,
    -- Empty for the account's own stories.
    author         TEXT NOT NULL,
    sent_at_ms     INTEGER NOT NULL,
    group_remote_id TEXT,
    -- JSON: {"media": {attachment}} or {"text": {...}}.
    content        TEXT NOT NULL,
    allows_replies INTEGER NOT NULL,
    viewed         INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (account_id, remote_id)
) STRICT;

CREATE INDEX stories_recent ON stories(account_id, sent_at_ms DESC);

-- A message request the account accepted stays accepted, even if the person is not a contact.
ALTER TABLE conversations ADD COLUMN accepted INTEGER NOT NULL DEFAULT 0;
