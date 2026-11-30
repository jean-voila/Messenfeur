-- Version 8. The waveform of voice messages, computed on the device from the audio once it is
-- available: one level per bar, from 0 to 255. Kept apart from the attachments, which a service
-- may describe again, so the waveform survives an update of the message.
CREATE TABLE waveforms (
    message_id TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    position   INTEGER NOT NULL,
    levels     BLOB NOT NULL,
    PRIMARY KEY (message_id, position)
) STRICT;
