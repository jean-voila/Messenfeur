-- Version 15. Instagram notices stored before the action link was dropped ("You changed the theme
-- to X. Customize chat") lose that last link, as new ones do.
UPDATE messages
SET body_text = rtrim(substr(body_text, 1, length(body_text) - length('Customize chat'))),
    preview   = rtrim(substr(preview, 1, length(preview) - length('Customize chat')))
WHERE body_kind = 'notice'
  AND body_text LIKE '% Customize chat'
  AND preview LIKE '% Customize chat'
  AND account_id IN (SELECT id FROM accounts WHERE service IN ('instagram', 'messenger'));
