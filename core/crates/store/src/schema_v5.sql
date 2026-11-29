-- Version 5. Replies and reactions.
-- The message a reply answers, by its service id: it may not be stored here yet.
ALTER TABLE messages ADD COLUMN reply_to_remote_id TEXT;

-- One reaction per person and message. The account's own reactions have an empty sender.
CREATE TABLE reactions (
    message_id       TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    sender_remote_id TEXT NOT NULL,
    emoji            TEXT NOT NULL,
    PRIMARY KEY (message_id, sender_remote_id)
) STRICT;

