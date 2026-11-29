-- Version 6. A message request: someone the account does not follow wrote first. It stays
-- out of the inbox until accepted.
ALTER TABLE conversations ADD COLUMN request INTEGER NOT NULL DEFAULT 0;
