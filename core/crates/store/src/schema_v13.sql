-- Version 13. Whether a conversation's wallpaper is dimmed behind the messages.
ALTER TABLE conversation_looks ADD COLUMN dim INTEGER NOT NULL DEFAULT 0;
