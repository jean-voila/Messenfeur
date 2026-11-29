-- Version 3. Profile pictures of participants, and preview images of attachments (video
-- thumbnails, link cards), both as service references (URLs) the apps load themselves.
-- The kind of each attachment and of each message preview, which the apps put into words.
ALTER TABLE participants ADD COLUMN avatar_ref TEXT;
ALTER TABLE attachments ADD COLUMN preview_ref TEXT;
ALTER TABLE attachments ADD COLUMN kind TEXT;
ALTER TABLE messages ADD COLUMN preview_kind TEXT;
