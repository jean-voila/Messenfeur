-- Version 4. Removes a message stored without its service id by an early Instagram import:
-- every later message without an id was taken for it.
DELETE FROM attachments WHERE message_id IN (SELECT id FROM messages WHERE remote_id = '');
DELETE FROM messages WHERE remote_id = '';
