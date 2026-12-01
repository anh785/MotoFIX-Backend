-- Run before deploying Task 2 (this project currently uses Hibernate ddl-auto=update,
-- and does not automatically execute Flyway migrations).
ALTER TABLE bookings ADD COLUMN IF NOT EXISTS last_search_at timestamp;

-- Legacy rounds did not record a start time, particularly when no offers were sent.
-- Their exact historical start cannot be reconstructed. Start a conservative wait
-- at migration time; subsequent rounds always persist their exact start.
UPDATE bookings SET last_search_at = CURRENT_TIMESTAMP
WHERE last_search_at IS NULL AND status = 'SEARCHING';
