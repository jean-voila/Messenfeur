-- Version 12. Spaces the person sorts conversations into, and how each conversation looks.

CREATE TABLE spaces (
    id       TEXT PRIMARY KEY,
    name     TEXT NOT NULL,
    -- An emoji, or "icon:<name>" for one of the apps' icons.
    symbol   TEXT NOT NULL,
    -- ARGB.
    color    INTEGER NOT NULL,
    position INTEGER NOT NULL
) STRICT;

ALTER TABLE conversations ADD COLUMN space_id TEXT REFERENCES spaces(id) ON DELETE SET NULL;

-- This device's choices for a conversation (theme, bubble palette, wallpaper), and the theme
-- its service shows to everyone in it (Instagram).
CREATE TABLE conversation_looks (
    account_id             TEXT NOT NULL,
    conversation_remote_id TEXT NOT NULL,
    theme                  TEXT,
    palette                TEXT,
    wallpaper              TEXT,
    service_theme          TEXT,
    service_checked_ms     INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (account_id, conversation_remote_id),
    FOREIGN KEY (account_id, conversation_remote_id)
        REFERENCES conversations(account_id, remote_id) ON DELETE CASCADE
) STRICT;

-- Themes a service offers (Instagram's catalog), as JSON.
CREATE TABLE service_themes (
    service    TEXT PRIMARY KEY,
    catalog    TEXT NOT NULL,
    updated_ms INTEGER NOT NULL
) STRICT;

-- Wallpaper pictures: the person's own photos and theme backgrounds, kept encrypted here.
CREATE TABLE wallpaper_images (
    id         TEXT PRIMARY KEY,
    mime       TEXT NOT NULL,
    data       BLOB NOT NULL,
    created_ms INTEGER NOT NULL
) STRICT;
