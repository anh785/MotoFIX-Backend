-- Run before deploying Mapbox integration (this project uses Hibernate ddl-auto=update
-- and does not automatically execute Flyway migrations).

CREATE TABLE IF NOT EXISTS public.provider_locations (
    provider_id UUID PRIMARY KEY REFERENCES public.provider_profile(id) ON DELETE CASCADE,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    location extensions.geography(Point, 4326) NOT NULL,
    accuracy_m DOUBLE PRECISION NOT NULL,
    heading DOUBLE PRECISION NULL,
    speed_mps DOUBLE PRECISION NULL,
    recorded_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_provider_locations_location_gist
    ON public.provider_locations USING GIST (location);

ALTER TABLE public.provider_locations ENABLE ROW LEVEL SECURITY;

ALTER TABLE public.booking_offers
    ADD COLUMN IF NOT EXISTS route_duration_seconds INTEGER NULL;
