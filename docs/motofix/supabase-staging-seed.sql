-- =============================================================================
-- MotoFix Supabase Staging Seed Data (Idempotent)
-- Purpose:
--   Populate Staging with roles and isolated test accounts (Customer, Provider, Admin).
--   Default password for all 3 staging accounts: Staging@123
--   NEVER run this on Production!
-- =============================================================================

BEGIN;

INSERT INTO public.roles (name)
VALUES ('CUSTOMER'), ('PROVIDER'), ('ADMIN')
ON CONFLICT (name) DO NOTHING;

-- 1. Staging Admin (admin@staging.motofix.test / Staging@123)
INSERT INTO public.users (
    full_name, email, phone, password_hash, status, "current_role", token_version
)
VALUES (
    'MotoFix Staging Admin',
    'admin@staging.motofix.test',
    '0900000001',
    extensions.crypt('Staging@123', extensions.gen_salt('bf')),
    'active',
    'ADMIN',
    0
)
ON CONFLICT (email) DO NOTHING;

INSERT INTO public.user_roles (user_id, role_id)
SELECT u.id, r.id
FROM public.users u
JOIN public.roles r ON r.name IN ('ADMIN', 'CUSTOMER')
WHERE u.email = 'admin@staging.motofix.test'
ON CONFLICT DO NOTHING;

-- 2. Staging Customer (customer@staging.motofix.test / Staging@123)
INSERT INTO public.users (
    full_name, email, phone, password_hash, status, "current_role", token_version
)
VALUES (
    'Khách Hàng Staging',
    'customer@staging.motofix.test',
    '0900000002',
    extensions.crypt('Staging@123', extensions.gen_salt('bf')),
    'active',
    'CUSTOMER',
    0
)
ON CONFLICT (email) DO NOTHING;

INSERT INTO public.user_roles (user_id, role_id)
SELECT u.id, r.id
FROM public.users u
JOIN public.roles r ON r.name = 'CUSTOMER'
WHERE u.email = 'customer@staging.motofix.test'
ON CONFLICT DO NOTHING;

INSERT INTO public.customer_vehicles (customer_id, brand, model, license_plate)
SELECT u.id, 'Honda', 'Air Blade 125', '59X3-00001'
FROM public.users u
WHERE u.email = 'customer@staging.motofix.test'
  AND NOT EXISTS (
      SELECT 1 FROM public.customer_vehicles v WHERE v.customer_id = u.id
  );

-- 3. Staging Approved Provider (provider@staging.motofix.test / Staging@123)
INSERT INTO public.users (
    full_name, email, phone, password_hash, status, "current_role", token_version
)
VALUES (
    'Thợ Cứu Hộ Staging',
    'provider@staging.motofix.test',
    '0900000003',
    extensions.crypt('Staging@123', extensions.gen_salt('bf')),
    'active',
    'PROVIDER',
    0
)
ON CONFLICT (email) DO NOTHING;

INSERT INTO public.user_roles (user_id, role_id)
SELECT u.id, r.id
FROM public.users u
JOIN public.roles r ON r.name IN ('CUSTOMER', 'PROVIDER')
WHERE u.email = 'provider@staging.motofix.test'
ON CONFLICT DO NOTHING;

INSERT INTO public.provider_profile (
    user_id,
    business_name,
    address,
    base_lat,
    base_lng,
    service_radius_km,
    approval_status,
    is_active,
    rating_avg,
    rating_count
)
SELECT
    u.id,
    'Tiệm Sửa Xe Staging Thủ Đức',
    'Khu phố 6, Linh Trung, Thủ Đức, TP. Hồ Chí Minh',
    10.8700,
    106.8031,
    10,
    'APPROVED',
    TRUE,
    5.0,
    1
FROM public.users u
WHERE u.email = 'provider@staging.motofix.test'
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO public.provider_locations (
    provider_id,
    latitude,
    longitude,
    accuracy_m,
    recorded_at,
    updated_at
)
SELECT
    p.id,
    10.8700,
    106.8031,
    15.0,
    NOW(),
    NOW()
FROM public.provider_profile p
JOIN public.users u ON u.id = p.user_id
WHERE u.email = 'provider@staging.motofix.test'
ON CONFLICT (provider_id) DO NOTHING;

COMMIT;
