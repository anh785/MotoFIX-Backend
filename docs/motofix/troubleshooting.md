# Hướng dẫn Xử lý Các Lỗi Thường Gặp (Troubleshooting)

---

## 1. Lỗi CORS (Cross-Origin Resource Sharing)
- **Triệu chứng**: Trình duyệt báo `Access to XMLHttpRequest ... has been blocked by CORS policy` khi gọi API từ Vercel sang Render.
- **Nguyên nhân & Cách xử lý**:
  1. Kiểm tra `AUTH_CORS_ALLOWED_ORIGINS` trên Render (Staging hoặc Production): phải khớp **chính xác** scheme + domain (ví dụ `https://motofix-staging.vercel.app`), **không** có dấu `/` ở cuối, phân tách nhiều domain bằng dấu phẩy `,`.
  2. Đảm bảo `vercel.json` không còn rule rewrite `/api/*` trỏ nhầm sang Backend khác môi trường.

---

## 2. Lỗi Refresh Token / Mất phiên sau F5 (Cross-Site Vercel ↔ Render)
- **Triệu chứng**: Đăng nhập thành công nhưng bấm `F5` bị văng về `/login` (`POST /api/auth/refresh` trả `401` hoặc thiếu cookie `motofix_refresh`).
- **Nguyên nhân & Cách xử lý**:
  1. Frontend (`*.vercel.app`) và Backend (`*.onrender.com`) nằm khác domain (cross-site), nên Render **bắt buộc** dùng:
     - `AUTH_REFRESH_COOKIE_SECURE=true`
     - `AUTH_REFRESH_COOKIE_SAME_SITE=None`
     *(Đã đặt mặc định trong `application-prod.properties` và `application-staging.properties`.)*
  2. Mọi request tới `/api/auth/login`, `/api/auth/refresh`, `/api/auth/logout` phải gửi kèm header `X-MotoFix-CSRF: 1` (đã tự động gắn trong `src/api/httpClient.ts`).
  3. Nếu gặp `409 CONCURRENT` khi nhiều tab refresh cùng lúc, `httpClient.ts` tự đợi `BroadcastChannel` (`sessionSync.ts`) nhận token mới thay vì clear phiên.

---

## 3. Lỗi GPS & Mapbox (Thợ không bật Online được / Không tìm thấy vị trí)
- **Triệu chứng**: Thợ bật nhận đơn bị báo vị trí GPS quá cũ hoặc sai số vượt ngưỡng; hoặc Mapbox Geocoding trả `429`.
- **Nguyên nhân & Cách xử lý**:
  1. Trên Production/Staging, Backend yêu cầu GPS còn mới `<= 300s` (`PROVIDER_LOCATION_MAX_AGE`) và độ chính xác `<= 200m` (`PROVIDER_LOCATION_MAX_ACCURACY_M`). Ở local dev trên PC không có chip GPS, dùng profile `dev` (`1000m`).
  2. Đảm bảo Frontend đang chạy trên **HTTPS** (hoặc `localhost`) và trình duyệt đã cấp quyền **Location**.
  3. Giữ `VITE_MAPBOX_GEOCODING_PERMANENT=false` nếu dùng Mapbox Free Tier để tránh lỗi `429 RATE_LIMIT_EXCEEDED`.

---

## 4. Lỗi WebSocket STOMP (`/ws`)
- **Triệu chứng**: Không nhận thông báo realtime hoặc liên tục `reconnecting` trên Render Free.
- **Nguyên nhân & Cách xử lý**:
  1. Kiểm tra `VITE_WS_URL` sử dụng `wss://` (HTTPS), không dùng `ws://` trên trang HTTPS.
  2. Kiểm tra `AUTH_CORS_ALLOWED_ORIGINS` trên Backend đã bao gồm origin của Frontend (vì `WebSocketConfig` dùng chung danh sách `allowedOrigins` cho `/ws`).
  3. Trên Render Free Tier, instance ngủ sau ~15 phút không có traffic khiến kết nối WS bị ngắt; `wsClient.ts` tự reconnect với backoff `1s → 2s → 4s → 8s → 15s` và đồng bộ lại snapshot HTTP khi kết nối lại.

---

## 5. Lỗi PostGIS & `JWT_SECRET` trên GitHub Actions CI
- **Lỗi 1: `type "extensions.geography" does not exist` khi nạp `supabase-staging-init.sql`**:
  - *Nguyên nhân*: Image `postgis/postgis:16-3.4` tạo database mặc định từ `template_postgis` có sẵn `postgis` ở schema `public`.
  - *Cách xử lý (đã áp dụng trong `.github/workflows/ci.yml`)*: Kết nối maintenance DB `postgres`, chạy `DROP DATABASE IF EXISTS motofix_ci;` và `CREATE DATABASE motofix_ci TEMPLATE template0 ENCODING 'UTF8';` trước khi nạp `supabase-staging-init.sql`.
- **Lỗi 2: `io.jsonwebtoken.io.DecodingException: Illegal base64 character: '-'`**:
  - *Nguyên nhân*: `JwtService` dùng `Decoders.BASE64.decode(secret)` nên `JWT_SECRET` bắt buộc phải là chuỗi Base64 hợp lệ (>= 32 byte).
  - *Cách xử lý (đã áp dụng trong `.github/workflows/ci.yml`)*: Sinh secret bằng `openssl rand -base64 64 | tr -d '\n'` và truyền qua `$GITHUB_ENV`.
