# Thiết kế Database, Migration, Storage & Bảo mật — MotoFix

## 1. Kiến trúc Database (PostgreSQL + PostGIS trên Supabase)

- **Extensions** (cài đặt trong schema `extensions`): `postgis`, `pgcrypto`.
- **Chính sách Schema Hibernate**:
  - `dev`: `spring.jpa.hibernate.ddl-auto=update`.
  - `staging` & `prod`: `spring.jpa.hibernate.ddl-auto=validate` (tuyệt đối không tự động thay đổi schema thật khi khởi động).
- **2 môi trường tách biệt**: Supabase Production (`main`) và Supabase Staging (`develop`, khởi tạo từ [supabase-staging-init.sql](./supabase-staging-init.sql) và dữ liệu kiểm thử [supabase-staging-seed.sql](./supabase-staging-seed.sql)).

### Danh sách 15 bảng chính

| Nhóm | Bảng | Mô tả & Ràng buộc nổi bật |
|---|---|---|
| **Identity & Session** | `roles`, `users`, `user_roles` | Lưu người dùng, `"current_role"`, `token_version` phục vụ thu hồi token tức thì |
| | `auth_sessions`, `auth_refresh_tokens` | Theo dõi phiên đăng nhập (`TIMESTAMPTZ`), token hash SHA-256 (`token_hash`), `replaced_by`, unique index 1 refresh token active mỗi phiên |
| **Customer & Provider** | `customer_vehicles` | Xe của khách hàng (`brand`, `model`, `license_plate`) |
| | `provider_profile` | Hồ sơ thợ, `approval_status` (`PENDING`/`APPROVED`/`REJECTED`), `base_lat`/`base_lng`, cột PostGIS `location extensions.geography(Point, 4326)` + GIST index |
| | `provider_locations` | Vị trí GPS live của thợ (`TIMESTAMPTZ`), `accuracy_m > 0`, `heading`, `speed_mps`, GIST index |
| **Rescue & Quote** | `bookings`, `booking_media` | Đơn cứu hộ (`problem_description NOT NULL`, tọa độ, `search_round`, `status`, `payment_method`), media đính kèm |
| | `booking_offers` | Offer gửi cho thợ (`distance_m`, `route_duration_seconds`, `expires_at`) |
| | `repair_quotes`, `repair_quote_items` | Báo giá theo phiên bản (`version`, `based_on_quote_id`, `total_amount`, `status`) và chi tiết hạng mục (`LABOR`/`PART`) |
| **Review & Chat** | `reviews` | Đánh giá 1–5 sao (ràng buộc `UNIQUE(booking_id)`, `rating BETWEEN 1 AND 5`) |
| | `chat_messages` | Lịch sử chat theo `booking_id` |

### Functions & Triggers
1. `trg_sync_provider_profile_location_geography` (`provider_profile`): Tự động đồng bộ cột `location` (`extensions.geography`) khi `base_lat` hoặc `base_lng` thay đổi.
2. `trg_sync_provider_location_geography` (`provider_locations`): Tự động đồng bộ `location` khi `latitude` hoặc `longitude` cập nhật.
3. `revoke_sessions_on_account_lock` (`users`): Khi `status` chuyển sang `'locked'`, tự động tăng `token_version` và thu hồi toàn bộ `auth_sessions` & `auth_refresh_tokens` đang mở.

---

## 2. Lịch sử SQL Migration (`src/main/resources/db/migration/`)

- `V1.5.0__drop_repair_quote_items_status.sql`: Chuẩn hóa bảng hạng mục báo giá.
- `V1.6.0__create_chat_messages_table.sql`: Tạo bảng `chat_messages` và index theo `(booking_id, created_at)`.
- `V1.7.0__add_booking_last_search_at.sql`: Thêm `last_search_at` phục vụ kiểm soát vòng tìm thợ.
- `V1.8.0__create_provider_locations_and_offer_duration.sql`: Tạo `provider_locations` (PostGIS + RLS) và thêm `route_duration_seconds`.
- `V1.8.1__harden_provider_locations_and_constraints.sql`: Chuyển `recorded_at`/`updated_at` sang `TIMESTAMPTZ`, thêm `CHECK` constraints và trigger PostGIS.
- `V1.9.0__create_auth_sessions_and_refresh_tokens.sql`: Tạo `auth_sessions`, `auth_refresh_tokens`, RLS và trigger khóa tài khoản.
- `V1.10.0__convert_timestamps_to_timestamptz.sql`: Tài liệu SQL chuẩn hóa 18 cột timestamp còn lại sang `TIMESTAMPTZ` (chỉ chạy thủ công có backup khi nâng cấp).
- **Bootstrap Staging & CI**: [supabase-staging-init.sql](./supabase-staging-init.sql) (gộp đầy đủ 15 bảng + PostGIS + trigger + RLS + bucket) & [supabase-staging-seed.sql](./supabase-staging-seed.sql).

---

## 3. Supabase Storage Buckets

| Bucket | Quyền truy cập | Giới hạn | Mục đích |
|---|---|---|---|
| `booking-images` | **Public** (Policy `SELECT` công khai) | `5 MB` (`jpg`, `png`, `webp`) | Ảnh sự cố xe khách hàng tải lên khi tạo đơn |
| `booking-videos` | **Public** (Policy `SELECT` công khai) | `50 MB` (`mp4`, `mov`, `webm`) | Video sự cố xe khách hàng tải lên |
| `provider-documents` | **Private** (Không public URL) | `5 MB` (`jpg`, `png`, `webp`) | Ảnh CCCD & Giấy phép kinh doanh của thợ; chỉ xem qua **Signed URL** ngắn hạn (`120s`) từ Backend |

---

## 4. Các lớp Bảo mật chính

1. **Xác thực JWT & Refresh Token Rotation**:
   - Access Token (`HS256`, `JWT_EXPIRATION=900000ms` = 15 phút) chỉ lưu trong **RAM (Zustand)** trên Frontend, không lưu `localStorage`.
   - Refresh Token (`30d`) lưu trong cookie `HttpOnly` (`motofix_refresh`, `Path=/api/auth`, `SameSite=None; Secure` khi chạy cross-site Vercel ↔ Render), hash SHA-256 trong `auth_refresh_tokens` và phát hiện reuse.
2. **Bảo vệ CSRF**: Các endpoint dùng cookie (`/api/auth/login`, `/api/auth/refresh`, `/api/auth/logout`) bắt buộc header `X-MotoFix-CSRF: 1`.
3. **CORS chặt chẽ**: Chỉ cho phép origin khớp danh sách `AUTH_CORS_ALLOWED_ORIGINS` (không dùng wildcard `*` với `allowCredentials=true`).
4. **Row Level Security (RLS)**: Bật RLS trên toàn bộ 15 bảng `public` để chặn truy cập trực tiếp qua Supabase PostgREST (`anon` / `authenticated`).
5. **Phân quyền WebSocket STOMP**: Xác thực JWT khi `CONNECT`, kiểm tra quyền `SUBSCRIBE` theo vai trò & chủ đơn, và lọc outbound qua `guardDelivery`.
6. **Quyền riêng tư Analytics (GA4)**: Tuân thủ Zero-PII (không gửi email, SĐT, GPS, địa chỉ, biển số, token), Consent Mode v2 và tắt mặc định trên `localhost`, `test`, `staging`.
