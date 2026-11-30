-- Version 11. Other ids the service gives a message. Signal names an edited message by the
-- timestamp of its latest revision in reactions, quotes and deletions on the account's phone.
CREATE TABLE message_aliases (
    account_id TEXT NOT NULL,
    remote_id  TEXT NOT NULL,
    message_id TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    PRIMARY KEY (account_id, remote_id)
) STRICT;
