-- Version 2. Credentials and other secret state of an account (encrypted with the rest of
-- the database), stored as one opaque value per account.
CREATE TABLE account_secrets (
    account_id    TEXT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    value         BLOB NOT NULL,
    updated_at_ms INTEGER NOT NULL
) STRICT;
