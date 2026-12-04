-- Version 16. Stories are not shown: Instagram stories shared in a conversation stay links, without their picture.
UPDATE attachments SET preview_ref = NULL
WHERE mime_type = 'application/x-instagram-share'
  AND (remote_ref LIKE 'https://www.instagram.com/stories/%' OR remote_ref LIKE 'https://instagram.com/stories/%');
