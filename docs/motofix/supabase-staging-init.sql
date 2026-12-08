-- =============================================================================
-- MotoFix Supabase Staging Bootstrap Script (Idempotent)
-- Purpose:
--   Initialize a dedicated Supabase Staging project (or ephemeral CI PostGIS DB)
--   with full schema, extensions, constraints, functions, triggers, RLS,
--   and Supabase Storage buckets/policies matching Production entities.
-- Safe to run multiple times on a fresh Staging database.
-- NEVER run this on Production!
-- =============================================================================

CREATE SCHEMA IF NOT EXISTS extensions;
CREATE EXTENSION IF NOT EXISTS postgis WITH SCHEMA extensions;
CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA extensions;

-- -----------------------------------------------------------------------------
-- 1. Core Identity & Auth Tables
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.roles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(30) NOT NULL UNIQUE
);

CREATE TABLE IF NOT EXISTS public.users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    full_name VARCHAR(100) NOT NULL,
    email VARCHAR(255) NOT NULL UNIQUE,
    phone VARCHAR(20) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'active',
    avatar_url VARCHAR(500) NULL,
    gender VARCHAR(20) NULL,
    "current_role" VARCHAR(30) NULL,
    token_version INTEGER NOT NULL DEFAULT 0,
    password_reset_token VARCHAR(100) NULL,
    password_reset_token_expiry TIMESTAMP WITHOUT TIME ZONE NULL,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS public.user_roles (
    user_id UUID NOT NULL REFERENCES public.users(id) ON DELETE CASCADE,
    role_id UUID NOT NULL REFERENCES public.roles(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE IF NOT EXISTS public.auth_sessions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES public.users(id) ON DELETE CASCADE,
    token_version INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ NULL,
    CONSTRAINT chk_auth_sessions_window CHECK (expires_at > created_at AND expires_at <= created_at + INTERVAL '720 hours')
);

CREATE INDEX IF NOT EXISTS auth_sessions_active_by_user
    ON public.auth_sessions (user_id, token_version, expires_at) WHERE revoked_at IS NULL;
CREATE INDEX IF NOT EXISTS auth_sessions_by_user ON public.auth_sessions (user_id);
CREATE INDEX IF NOT EXISTS auth_sessions_by_expiry ON public.auth_sessions (expires_at);

CREATE TABLE IF NOT EXISTS public.auth_refresh_tokens (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES public.auth_sessions(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ NULL,
    replaced_by UUID NULL,
    UNIQUE (session_id, id),
    FOREIGN KEY (session_id, replaced_by) REFERENCES public.auth_refresh_tokens(session_id, id),
    CONSTRAINT chk_auth_refresh_tokens_expiry CHECK (expires_at >= created_at),
    CONSTRAINT chk_auth_refresh_tokens_replaced CHECK (replaced_by IS NULL OR (revoked_at IS NOT NULL AND replaced_by <> id))
);

CREATE UNIQUE INDEX IF NOT EXISTS auth_refresh_tokens_one_active_per_session
    ON public.auth_refresh_tokens (session_id) WHERE revoked_at IS NULL;

-- -----------------------------------------------------------------------------
-- 2. Vehicles, Provider Profile & Live Provider Location (PostGIS)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.customer_vehicles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id UUID NOT NULL REFERENCES public.users(id) ON DELETE CASCADE,
    brand VARCHAR(100) NOT NULL,
    model VARCHAR(100) NOT NULL,
    license_plate VARCHAR(30) NULL,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS public.provider_profile (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL UNIQUE REFERENCES public.users(id) ON DELETE CASCADE,
    business_name VARCHAR(255) NULL,
    id_document_url VARCHAR(255) NULL,
    business_license_url VARCHAR(255) NULL,
    address TEXT NULL,
    base_lat REAL NULL,
    base_lng REAL NULL,
    location extensions.geography(Point, 4326) NULL,
    service_radius_km REAL NULL,
    approval_status VARCHAR(255) NULL DEFAULT 'PENDING',
    rejection_reason VARCHAR(500) NULL,
    is_active BOOLEAN NOT NULL DEFAULT FALSE,
    rating_avg REAL NULL,
    rating_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_provider_profile_location_gist
    ON public.provider_profile USING GIST (location);

CREATE TABLE IF NOT EXISTS public.provider_locations (
    provider_id UUID PRIMARY KEY REFERENCES public.provider_profile(id) ON DELETE CASCADE,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    location extensions.geography(Point, 4326) NOT NULL,
    accuracy_m DOUBLE PRECISION NOT NULL,
    heading DOUBLE PRECISION NULL,
    speed_mps DOUBLE PRECISION NULL,
    recorded_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_provider_locations_lat CHECK (latitude BETWEEN -90.0 AND 90.0),
    CONSTRAINT chk_provider_locations_lng CHECK (longitude BETWEEN -180.0 AND 180.0),
    CONSTRAINT chk_provider_locations_accuracy CHECK (accuracy_m > 0),
    CONSTRAINT chk_provider_locations_heading CHECK (heading IS NULL OR (heading >= 0.0 AND heading <= 360.0)),
    CONSTRAINT chk_provider_locations_speed CHECK (speed_mps IS NULL OR speed_mps >= 0.0)
);

CREATE INDEX IF NOT EXISTS idx_provider_locations_location_gist
    ON public.provider_locations USING GIST (location);

-- -----------------------------------------------------------------------------
-- 3. Bookings, Offers, Media, Quotes, Reviews & Chat
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.bookings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    problem_description TEXT NOT NULL,
    address TEXT NULL,
    vehicle_brand VARCHAR(100) NULL,
    vehicle_model VARCHAR(100) NULL,
    vehicle_license_plate VARCHAR(30) NULL,
    search_round INTEGER NULL DEFAULT 1,
    last_search_at TIMESTAMP WITHOUT TIME ZONE NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    status VARCHAR(255) NOT NULL DEFAULT 'SEARCHING',
    payment_method VARCHAR(20) NULL,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE NULL,
    completed_at TIMESTAMP WITHOUT TIME ZONE NULL,
    customer_id UUID NOT NULL REFERENCES public.users(id),
    provider_id UUID NULL REFERENCES public.provider_profile(id)
);

CREATE INDEX IF NOT EXISTS idx_bookings_customer_created ON public.bookings (customer_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_bookings_provider_created ON public.bookings (provider_id, created_at DESC);

CREATE TABLE IF NOT EXISTS public.booking_media (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id UUID NOT NULL REFERENCES public.bookings(id) ON DELETE CASCADE,
    url VARCHAR(255) NOT NULL,
    type VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS public.booking_offers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    status VARCHAR(20) NOT NULL,
    estimated_min NUMERIC(12, 0) NULL,
    estimated_max NUMERIC(12, 0) NULL,
    estimated_arrival_minutes INTEGER NULL,
    note TEXT NULL,
    distance_m DOUBLE PRECISION NULL,
    route_duration_seconds INTEGER NULL,
    booking_id UUID NOT NULL REFERENCES public.bookings(id) ON DELETE CASCADE,
    provider_id UUID NOT NULL REFERENCES public.provider_profile(id) ON DELETE CASCADE,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    CONSTRAINT chk_booking_offers_route_duration CHECK (route_duration_seconds IS NULL OR route_duration_seconds >= 0)
);

CREATE INDEX IF NOT EXISTS idx_booking_offers_booking_status ON public.booking_offers (booking_id, status);
CREATE INDEX IF NOT EXISTS idx_booking_offers_provider_status ON public.booking_offers (provider_id, status);

CREATE TABLE IF NOT EXISTS public.repair_quotes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id UUID NOT NULL REFERENCES public.bookings(id) ON DELETE CASCADE,
    version INTEGER NOT NULL DEFAULT 1,
    based_on_quote_id UUID NULL REFERENCES public.repair_quotes(id),
    diagnosis_note TEXT NULL,
    total_amount NUMERIC(12, 2) NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    responded_at TIMESTAMP WITHOUT TIME ZONE NULL
);

CREATE TABLE IF NOT EXISTS public.repair_quote_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    quote_id UUID NOT NULL REFERENCES public.repair_quotes(id) ON DELETE CASCADE,
    item_type VARCHAR(20) NOT NULL,
    name VARCHAR(255) NOT NULL,
    quantity INTEGER NOT NULL DEFAULT 1,
    unit_price NUMERIC(12, 2) NOT NULL DEFAULT 0,
    description TEXT NULL,
    amount NUMERIC(12, 2) NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS public.reviews (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id UUID NOT NULL REFERENCES public.bookings(id) ON DELETE CASCADE,
    provider_id UUID NOT NULL REFERENCES public.provider_profile(id),
    rating INTEGER NOT NULL,
    comment TEXT NULL,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reviews_booking_id UNIQUE (booking_id),
    CONSTRAINT chk_reviews_rating CHECK (rating BETWEEN 1 AND 5)
);

CREATE TABLE IF NOT EXISTS public.chat_messages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id UUID NOT NULL REFERENCES public.bookings(id) ON DELETE CASCADE,
    sender_id UUID NOT NULL REFERENCES public.users(id) ON DELETE CASCADE,
    message TEXT NOT NULL,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_chat_messages_booking_created
    ON public.chat_messages (booking_id, created_at ASC);

-- -----------------------------------------------------------------------------
-- 4. Functions & Triggers
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.sync_provider_profile_location_geography()
RETURNS TRIGGER AS $$
BEGIN
    IF NEW.base_lat IS NOT NULL AND NEW.base_lng IS NOT NULL THEN
        NEW.location := extensions.ST_SetSRID(extensions.ST_MakePoint(NEW.base_lng, NEW.base_lat), 4326)::extensions.geography;
    ELSE
        NEW.location := NULL;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_sync_provider_profile_location_geography ON public.provider_profile;
CREATE TRIGGER trg_sync_provider_profile_location_geography
    BEFORE INSERT OR UPDATE OF base_lat, base_lng ON public.provider_profile
    FOR EACH ROW
    EXECUTE FUNCTION public.sync_provider_profile_location_geography();

CREATE OR REPLACE FUNCTION public.sync_provider_location_geography()
RETURNS TRIGGER AS $$
BEGIN
    NEW.location := extensions.ST_SetSRID(extensions.ST_MakePoint(NEW.longitude, NEW.latitude), 4326)::extensions.geography;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_sync_provider_location_geography ON public.provider_locations;
CREATE TRIGGER trg_sync_provider_location_geography
    BEFORE INSERT OR UPDATE OF latitude, longitude ON public.provider_locations
    FOR EACH ROW
    EXECUTE FUNCTION public.sync_provider_location_geography();

CREATE OR REPLACE FUNCTION public.revoke_sessions_on_account_lock() RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
    NEW.token_version := GREATEST(COALESCE(NEW.token_version, 0), COALESCE(OLD.token_version, 0) + 1);
    UPDATE public.auth_sessions SET revoked_at = statement_timestamp()
    WHERE user_id = NEW.id AND revoked_at IS NULL;
    UPDATE public.auth_refresh_tokens t SET revoked_at = statement_timestamp()
    FROM public.auth_sessions s
    WHERE s.user_id = NEW.id AND t.session_id = s.id AND t.revoked_at IS NULL;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS revoke_sessions_on_account_lock ON public.users;
CREATE TRIGGER revoke_sessions_on_account_lock
    BEFORE UPDATE OF status ON public.users
    FOR EACH ROW
    WHEN (LOWER(NEW.status) = 'locked' AND LOWER(OLD.status) IS DISTINCT FROM 'locked')
    EXECUTE FUNCTION public.revoke_sessions_on_account_lock();

-- -----------------------------------------------------------------------------
-- 5. Row Level Security (Lock down direct PostgREST access; Spring Boot connects as DB owner)
-- -----------------------------------------------------------------------------
ALTER TABLE public.roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.auth_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.auth_refresh_tokens ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.customer_vehicles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.provider_profile ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.provider_locations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.bookings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.booking_media ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.booking_offers ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.repair_quotes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.repair_quote_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.reviews ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.chat_messages ENABLE ROW LEVEL SECURITY;

-- -----------------------------------------------------------------------------
-- 6. Supabase Storage Buckets & Policies (Skipped cleanly on plain PostGIS CI)
-- -----------------------------------------------------------------------------
DO $$
BEGIN
    IF to_regclass('storage.buckets') IS NOT NULL THEN
        INSERT INTO storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
        VALUES
            ('booking-images', 'booking-images', TRUE, 5242880, ARRAY['image/jpeg', 'image/png', 'image/webp']),
            ('booking-videos', 'booking-videos', TRUE, 52428800, ARRAY['video/mp4', 'video/quicktime', 'video/webm']),
            ('provider-documents', 'provider-documents', FALSE, 5242880, ARRAY['image/jpeg', 'image/png', 'image/webp'])
        ON CONFLICT (id) DO UPDATE SET
            public = EXCLUDED.public,
            file_size_limit = EXCLUDED.file_size_limit,
            allowed_mime_types = EXCLUDED.allowed_mime_types;

        DROP POLICY IF EXISTS "Public read booking-images" ON storage.objects;
        CREATE POLICY "Public read booking-images"
            ON storage.objects FOR SELECT
            USING (bucket_id = 'booking-images');

        DROP POLICY IF EXISTS "Public read booking-videos" ON storage.objects;
        CREATE POLICY "Public read booking-videos"
            ON storage.objects FOR SELECT
            USING (bucket_id = 'booking-videos');
    END IF;
END $$;
