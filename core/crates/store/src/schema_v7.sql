-- Version 7. Disappearing messages: the timer each conversation applies to new messages, and
-- the messages counting down. A message's countdown starts when it is read (received) or
-- sent (the account's own), as in Signal.
CREATE TABLE disappearing (
    account_id   TEXT NOT NULL,
    remote_id    TEXT NOT NULL,
    seconds      INTEGER NOT NULL,
    PRIMARY KEY (account_id, remote_id),
    FOREIGN KEY (account_id, remote_id)
        REFERENCES conversations(account_id, remote_id) ON DELETE CASCADE
) STRICT;

CREATE TABLE expirations (
    message_id    TEXT PRIMARY KEY REFERENCES messages(id) ON DELETE CASCADE,
    seconds       INTEGER NOT NULL,
    -- NULL until the countdown starts.
    expires_at_ms INTEGER
) STRICT;

CREATE INDEX expirations_due ON expirations(expires_at_ms) WHERE expires_at_ms IS NOT NULL;
