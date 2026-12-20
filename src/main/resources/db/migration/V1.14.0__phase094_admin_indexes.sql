-- Phase 09.4: Performance indexes for Admin bookings, users, and dashboard queries
-- Idempotent script safe to execute multiple times on PostgreSQL / Supabase.

CREATE INDEX IF NOT EXISTS idx_bookings_created_id_desc
    ON public.bookings (created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_bookings_status_created
    ON public.bookings (status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_repair_quotes_booking_status
    ON public.repair_quotes (booking_id, status, version DESC);

CREATE INDEX IF NOT EXISTS idx_users_created_id_desc
    ON public.users (created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_users_status_created_id
    ON public.users (status, created_at DESC, id DESC);
