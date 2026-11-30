-- Version 9. Poll votes, one set per voter (the account's own with an empty voter), and
-- accepted message requests.
CREATE TABLE poll_votes (
    message_id TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    voter      TEXT NOT NULL,
    -- Comma-separated option indexes; empty when the voter took their vote back.
    options    TEXT NOT NULL,
    -- Each new vote of a voter counts one more; an older one never replaces a newer one.
    vote_count INTEGER NOT NULL,
    PRIMARY KEY (message_id, voter)
) STRICT;

-- A message request the account accepted stays accepted, even if the person is not a contact.
ALTER TABLE conversations ADD COLUMN accepted INTEGER NOT NULL DEFAULT 0;
