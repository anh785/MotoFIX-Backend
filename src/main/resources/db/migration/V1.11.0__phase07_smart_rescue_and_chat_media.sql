-- Phase 07: Smart Rescue adaptive search round count + Chat media metadata
ALTER TABLE bookings
    ADD COLUMN IF NOT EXISTS last_search_candidates_count INTEGER;

ALTER TABLE chat_messages
    ALTER COLUMN message DROP NOT NULL;

ALTER TABLE chat_messages
    ADD COLUMN IF NOT EXISTS media_path VARCHAR(500),
    ADD COLUMN IF NOT EXISTS media_type VARCHAR(16),
    ADD COLUMN IF NOT EXISTS media_mime_type VARCHAR(100),
    ADD COLUMN IF NOT EXISTS media_size_bytes BIGINT;
