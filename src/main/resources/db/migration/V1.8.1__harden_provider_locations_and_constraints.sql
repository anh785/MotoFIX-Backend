-- Supplemental hardening migration for Mapbox & Provider GPS on Supabase
-- 1. Convert recorded_at and updated_at to TIMESTAMPTZ to prevent timezone drift
ALTER TABLE public.provider_locations
    ALTER COLUMN recorded_at TYPE TIMESTAMPTZ USING recorded_at AT TIME ZONE 'Asia/Ho_Chi_Minh',
    ALTER COLUMN updated_at TYPE TIMESTAMPTZ USING updated_at AT TIME ZONE 'Asia/Ho_Chi_Minh';

ALTER TABLE public.provider_locations
    ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP;

-- 2. Add CHECK constraints for coordinates, accuracy, heading, speed, and route duration
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_provider_locations_lat') THEN
        ALTER TABLE public.provider_locations ADD CONSTRAINT chk_provider_locations_lat CHECK (latitude BETWEEN -90.0 AND 90.0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_provider_locations_lng') THEN
        ALTER TABLE public.provider_locations ADD CONSTRAINT chk_provider_locations_lng CHECK (longitude BETWEEN -180.0 AND 180.0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_provider_locations_accuracy') THEN
        ALTER TABLE public.provider_locations ADD CONSTRAINT chk_provider_locations_accuracy CHECK (accuracy_m > 0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_provider_locations_heading') THEN
        ALTER TABLE public.provider_locations ADD CONSTRAINT chk_provider_locations_heading CHECK (heading IS NULL OR (heading >= 0.0 AND heading <= 360.0));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_provider_locations_speed') THEN
        ALTER TABLE public.provider_locations ADD CONSTRAINT chk_provider_locations_speed CHECK (speed_mps IS NULL OR speed_mps >= 0.0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_booking_offers_route_duration') THEN
        ALTER TABLE public.booking_offers ADD CONSTRAINT chk_booking_offers_route_duration CHECK (route_duration_seconds IS NULL OR route_duration_seconds >= 0);
    END IF;
END $$;

-- 3. Trigger to keep PostGIS location always synchronized with latitude/longitude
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
