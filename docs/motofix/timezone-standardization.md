# Chuẩn hóa Thời gian và Múi giờ Toàn hệ thống MotoFix

## 1. Kết quả kiểm tra Schema thực tế trên Supabase

- **Session timezone mặc định của PostgreSQL trên Supabase**: `UTC`.
- **Các bảng đã dùng `TIMESTAMPTZ` (3 bảng)**:
  - `auth_sessions` (`created_at`, `expires_at`, `revoked_at`)
  - `auth_refresh_tokens` (`created_at`, `expires_at`, `revoked_at`)
  - `provider_locations` (`recorded_at`, `updated_at`)
- **Các bảng đang dùng `TIMESTAMP WITHOUT TIME ZONE` (10 bảng, 18 cột)**:
  - `bookings`: `created_at`, `updated_at`, `completed_at`, `last_search_at`
  - `booking_offers`: `created_at`, `expires_at`
  - `booking_media`: `created_at`
  - `chat_messages`: `created_at`
  - `customer_vehicles`: `created_at`, `updated_at`
  - `provider_profile`: `created_at`, `updated_at`
  - `repair_quotes`: `created_at`, `responded_at`
  - `repair_quote_items`: `created_at`
  - `reviews`: `created_at`
  - `users`: `created_at`, `updated_at`, `password_reset_token_expiry`
- **Dữ liệu hỗn hợp đã xác nhận trên Supabase**:
  - Trước chuẩn hóa, các entity trên dùng `LocalDateTime.now()`, nên Local (`UTC+7`) ghi giờ `UTC+7` còn Render (`UTC`) ghi giờ `UTC` vào cùng cột `TIMESTAMP WITHOUT TIME ZONE` (ví dụ một bản ghi `bookings` có `created_at = 2026-12-06 12:46:19` từ Local nhưng `updated_at = 2026-12-06 06:05:14` từ Render).

---

## 2. Nguyên nhân gốc rễ các lỗi đã phát hiện

1. **Offer hết hạn ngay lập tức và hiển thị lệch 7 giờ**:
   - `BookingOffer`, `IncomingOfferResponse`, `BookingOfferSummaryResponse` dùng `LocalDateTime`.
   - Khi Backend chạy trên Render (`UTC`), `expiresAt` và `sentAt` được serialize thành chuỗi không có `Z` (ví dụ `"2026-12-06T07:15:00"`). Frontend ở Việt Nam (`UTC+7`) diễn giải chuỗi không có offset là `07:15+07:00` — tức sớm hơn thực tế 7 giờ — khiến Offer vừa tạo (hạn 30 phút) bị tính `remaining <= 0` ngay lập tức và hiển thị giờ nhận lệch 7 tiếng.
   - Ngoài ra, khi Local (`UTC+7`) và Render (`UTC`) dùng chung Supabase, `OfferExpirationJob` trên Local so sánh `LocalDateTime.now()` (13:xx) với `expires_at` do Render ghi (07:xx), dẫn tới hết hạn nhầm Offer.
2. **Các mốc thời gian REST API và WebSocket khác thiếu `Z`**:
   - `BookingResponse`, `BookingRouteResponse`, `SearchAvailabilityResponse`, `SearchRoundResponse`, `SyncEventPayload`, `ChatMessageResponse`, `QuoteResponse`, `QuoteItemResponse`, `ReviewResponse`, `ProviderProfileResponse`, `UserProfileResponse`, `VehicleResponse`, `ErrorResponse` đều dùng `LocalDateTime` thay vì `Instant`.
3. **Thống kê doanh thu ngày phụ thuộc múi giờ JVM**:
   - `ProviderService.getProviderRevenue` dùng `LocalDate.now(clock)` và `targetDate.atStartOfDay()` theo múi giờ JVM thay vì `Asia/Ho_Chi_Minh`.
4. **Frontend có 2 chỗ parse/format trực tiếp bằng `new Date(...)`**:
   - `BookingSearchingPage.tsx` (`nextSearchAvailableAt`) và `CustomerBookingsPage.tsx` (`activeBooking.createdAt`) không đi qua helper chuẩn `parseBackendDateTime` / `formatBackendDateTime`.

---

## 3. Giải pháp chuẩn hóa hai pha (An toàn với `ddl-auto=validate`)

### Pha A (Đã triển khai trong code — Tương thích 100% schema hiện tại, không sửa DB)
- Thêm `UtcInstantAttributeConverter` (áp dụng bằng `@Convert` trên 18 cột `TIMESTAMP WITHOUT TIME ZONE`, **không** `autoApply` để không đụng `TIMESTAMPTZ` như `ProviderLocation`, và không đặt `hibernate.jdbc.time_zone=UTC` để tránh Hibernate 7 dịch kép `LocalDateTime` khi JVM ở `Asia/Ho_Chi_Minh`):
  - Mọi `Instant` đều đọc/ghi thống nhất theo **UTC** xuống DB dù JVM chạy ở `UTC` hay `Asia/Ho_Chi_Minh`.
  - Hibernate `ddl-auto=validate` vẫn pass hoàn toàn trên schema hiện tại của Supabase.
- Chuyển toàn bộ Entity, Repository query, Service, Mapper, Scheduler, REST DTO và WebSocket `SyncEventPayload` sang `Instant` (serialize ISO 8601 UTC có hậu tố `Z`).
- Chuẩn hóa tính doanh thu ngày theo `AppConfig.BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")` với nửa khoảng `[startInclusive, endExclusive)`.
- Đồng bộ Frontend sử dụng `parseBackendDateTime` và `formatBackendDateTime` ở mọi nơi.

### Pha B (Migration Supabase — Chờ duyệt trước khi thực thi)
- File migration chuẩn bị sẵn: `src/main/resources/db/migration/V1.10.0__convert_timestamps_to_timestamptz.sql`.
- **Rủi ro & Lưu ý quan trọng**:
  - Do dữ liệu cũ trong 10 bảng gồm cả bản ghi `UTC+7` (Local cũ) lẫn bản ghi `UTC` (Render cũ và code mới sau Pha A), cần **backup 10 bảng** và xác định mốc thời gian cắt (`cutover`) hoặc kiểm tra dữ liệu thực tế trước khi chạy `ALTER TABLE ... TYPE TIMESTAMPTZ`.
  - `users.password_reset_token_expiry` luôn được ghi ở `UTC` ngay từ đầu, nên luôn convert bằng `AT TIME ZONE 'UTC'`.
  - Sau khi chạy migration `V1.10.0` thành công, có thể gỡ `@Convert(converter = UtcInstantAttributeConverter.class)` khỏi 10 entity và đổi `@Param("now") LocalDateTime` sang `Instant` trong `ProviderProfileRepository.findNearbyEligibleProviders`.
- **Rollback**: Khối SQL rollback đầy đủ được đính kèm cuối file `V1.10.0__convert_timestamps_to_timestamptz.sql`.

---

## 4. Checklist cho người vận hành trước và sau deploy Render

1. **Trước khi deploy Render**:
   - Đảm bảo không chạy đồng thời Backend bản cũ (chưa chuẩn hóa) và Backend bản mới cùng ghi vào các bảng `bookings` / `booking_offers` trên cùng một Supabase.
   - Đóng hoặc hủy các `booking_offers` cũ đang `PENDING` có mốc `expires_at` ghi lệch múi giờ từ trước nếu cần test sạch.
2. **Triển khai Backend mới lên Render & Frontend lên Vercel**:
   - Backend trên Render giữ `SPRING_PROFILES_ACTIVE=prod` (`ddl-auto=validate`).
   - Toàn bộ response REST và WebSocket mới sẽ trả timestamp có hậu tố `Z` (ISO 8601 UTC).
3. **Kiểm tra sau deploy**:
   - Tạo booking mới → kiểm tra `createdAt`, `lastSearchAt`, `nextSearchAvailableAt` có hậu tố `Z`.
   - Thợ nhận `OFFER_NEW` → kiểm tra `sentAt` và `expiresAt` có hậu tố `Z`, countdown bắt đầu ~30:00 (không hết hạn ngay), giờ hiển thị khớp giờ thiết bị (`UTC+7`).
   - Hoàn tất đơn & xác nhận thanh toán → kiểm tra `GET /api/providers/me/revenue` qua mốc `00:00 UTC+7` (`17:00 UTC`).
4. **Sau khi ổn định (tùy chọn)**:
   - Phê duyệt và chạy backup + `V1.10.0__convert_timestamps_to_timestamptz.sql` trên Supabase SQL Editor.
