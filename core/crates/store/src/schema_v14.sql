-- Version 14. Notices keep their own kind in previews, so the inbox does not put a sender before them.
UPDATE messages SET preview_kind = 'notice' WHERE body_kind = 'notice';
