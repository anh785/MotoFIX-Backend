-- =============================================================================
-- MotoFix Supabase Timezone Standardization Migration (MANUAL EXECUTION ONLY)
-- Do NOT execute automatically without reviewing backups and legacy row cutoffs.
--
-- Purpose:
--   Convert remaining 18 TIMESTAMP WITHOUT TIME ZONE columns across 10 tables
--   to TIMESTAMPTZ so Supabase natively stores timezone-aware instants,
--   matching auth_sessions, auth_refresh_tokens, and provider_locations.
--
-- Pre-migration Audit Findings (2026-12-06):
--   1. Existing columns in these 10 tables are TIMESTAMP WITHOUT TIME ZONE.
--   2. Most historical rows were written by Local JVM (Asia/Ho_Chi_Minh, UTC+7),
--      except:
--        - users.password_reset_token_expiry: always written in UTC by PasswordRecoveryService.
--        - Rows written by Render (UTC) or Backend with UtcInstantAttributeConverter (UTC).
--   3. Because mixed UTC+7 and UTC rows exist in TIMESTAMP columns prior to
--      deploying UtcInstantAttributeConverter, adjust :cutover_utc (or per-row predicates)
--      before running on production data.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- STEP 0: Pre-check & Backup (RUN BEFORE ALTERING TABLES)
-- -----------------------------------------------------------------------------
-- Example read-only checks:
-- SELECT count(*) FROM public.bookings;
-- SELECT count(*) FROM public.booking_offers;
-- SELECT id, created_at, updated_at, completed_at, last_search_at FROM public.bookings ORDER BY created_at DESC LIMIT 20;

-- Optional lightweight backup tables (drop after verification):
-- CREATE TABLE public._bak_bookings_ts          AS SELECT id, created_at, updated_at, completed_at, last_search_at FROM public.bookings;
-- CREATE TABLE public._bak_booking_offers_ts    AS SELECT id, created_at, expires_at FROM public.booking_offers;
-- CREATE TABLE public._bak_booking_media_ts     AS SELECT id, created_at FROM public.booking_media;
-- CREATE TABLE public._bak_chat_messages_ts     AS SELECT id, created_at FROM public.chat_messages;
-- CREATE TABLE public._bak_customer_vehicles_ts AS SELECT id, created_at, updated_at FROM public.customer_vehicles;
-- CREATE TABLE public._bak_provider_profile_ts  AS SELECT id, created_at, updated_at FROM public.provider_profile;
-- CREATE TABLE public._bak_repair_quotes_ts     AS SELECT id, created_at, responded_at FROM public.repair_quotes;
-- CREATE TABLE public._bak_repair_quote_items_ts AS SELECT id, created_at FROM public.repair_quote_items;
-- CREATE TABLE public._bak_reviews_ts           AS SELECT id, created_at FROM public.reviews;
-- CREATE TABLE public._bak_users_ts             AS SELECT id, created_at, updated_at, password_reset_token_expiry FROM public.users;

-- -----------------------------------------------------------------------------
-- STEP 1: Convert columns to TIMESTAMPTZ
-- NOTE: Replace 'UTC' below with 'Asia/Ho_Chi_Minh' ONLY for columns/rows
--       known to have been written in local UTC+7 wall-clock time.
--       If the new Backend (with UtcInstantAttributeConverter) is already writing
--       all new rows in UTC, convert legacy rows first or use a CASE expression:
--       USING CASE WHEN created_at >= TIMESTAMP '<cutover>' THEN created_at AT TIME ZONE 'UTC'
--                  ELSE created_at AT TIME ZONE 'Asia/Ho_Chi_Minh' END
-- -----------------------------------------------------------------------------
BEGIN;

ALTER TABLE public.bookings
    ALTER COLUMN created_at     TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC',
    ALTER COLUMN updated_at     TYPE TIMESTAMPTZ USING updated_at AT TIME ZONE 'UTC',
    ALTER COLUMN completed_at   TYPE TIMESTAMPTZ USING completed_at AT TIME ZONE 'UTC',
    ALTER COLUMN last_search_at TYPE TIMESTAMPTZ USING last_search_at AT TIME ZONE 'UTC';

ALTER TABLE public.booking_offers
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC',
    ALTER COLUMN expires_at TYPE TIMESTAMPTZ USING expires_at AT TIME ZONE 'UTC';

ALTER TABLE public.booking_media
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC';

ALTER TABLE public.chat_messages
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC';

ALTER TABLE public.customer_vehicles
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC',
    ALTER COLUMN updated_at TYPE TIMESTAMPTZ USING updated_at AT TIME ZONE 'UTC';

ALTER TABLE public.provider_profile
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC',
    ALTER COLUMN updated_at TYPE TIMESTAMPTZ USING updated_at AT TIME ZONE 'UTC';

ALTER TABLE public.repair_quotes
    ALTER COLUMN created_at   TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC',
    ALTER COLUMN responded_at TYPE TIMESTAMPTZ USING responded_at AT TIME ZONE 'UTC';

ALTER TABLE public.repair_quote_items
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC';

ALTER TABLE public.reviews
    ALTER COLUMN created_at TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC';

ALTER TABLE public.users
    ALTER COLUMN created_at                  TYPE TIMESTAMPTZ USING created_at AT TIME ZONE 'UTC',
    ALTER COLUMN updated_at                  TYPE TIMESTAMPTZ USING updated_at AT TIME ZONE 'UTC',
    ALTER COLUMN password_reset_token_expiry TYPE TIMESTAMPTZ USING password_reset_token_expiry AT TIME ZONE 'UTC';

COMMIT;

-- -----------------------------------------------------------------------------
-- STEP 2: Code alignment AFTER applying this migration
--   After all 18 columns are TIMESTAMPTZ in Supabase:
--   1. Remove @Convert(converter = UtcInstantAttributeConverter.class) from those 10 entities
--      so Hibernate binds Instant natively as TIMESTAMPTZ (just like ProviderLocation).
--   2. Change ProviderProfileRepository.findNearbyEligibleProviders `@Param("now")`
--      from LocalDateTime to Instant.
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- ROLLBACK SQL (If needed immediately after migration)
-- -----------------------------------------------------------------------------
-- BEGIN;
-- ALTER TABLE public.bookings
--     ALTER COLUMN created_at     TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC',
--     ALTER COLUMN updated_at     TYPE TIMESTAMP WITHOUT TIME ZONE USING updated_at AT TIME ZONE 'UTC',
--     ALTER COLUMN completed_at   TYPE TIMESTAMP WITHOUT TIME ZONE USING completed_at AT TIME ZONE 'UTC',
--     ALTER COLUMN last_search_at TYPE TIMESTAMP WITHOUT TIME ZONE USING last_search_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.booking_offers
--     ALTER COLUMN created_at TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC',
--     ALTER COLUMN expires_at TYPE TIMESTAMP WITHOUT TIME ZONE USING expires_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.booking_media
--     ALTER COLUMN created_at TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.chat_messages
--     ALTER COLUMN created_at TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.customer_vehicles
--     ALTER COLUMN created_at TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC',
--     ALTER COLUMN updated_at TYPE TIMESTAMP WITHOUT TIME ZONE USING updated_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.provider_profile
--     ALTER COLUMN created_at TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC',
--     ALTER COLUMN updated_at TYPE TIMESTAMP WITHOUT TIME ZONE USING updated_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.repair_quotes
--     ALTER COLUMN created_at   TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC',
--     ALTER COLUMN responded_at TYPE TIMESTAMP WITHOUT TIME ZONE USING responded_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.repair_quote_items
--     ALTER COLUMN created_at TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.reviews
--     ALTER COLUMN created_at TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC';
-- ALTER TABLE public.users
--     ALTER COLUMN created_at                  TYPE TIMESTAMP WITHOUT TIME ZONE USING created_at AT TIME ZONE 'UTC',
--     ALTER COLUMN updated_at                  TYPE TIMESTAMP WITHOUT TIME ZONE USING updated_at AT TIME ZONE 'UTC',
--     ALTER COLUMN password_reset_token_expiry TYPE TIMESTAMP WITHOUT TIME ZONE USING password_reset_token_expiry AT TIME ZONE 'UTC';
-- COMMIT;
