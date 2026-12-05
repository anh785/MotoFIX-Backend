# Hướng dẫn triển khai MotoFix Backend lên Render (Docker)

Tài liệu này hướng dẫn cấu hình và triển khai `IE104-InternetVaCongNgheWeb-Backend` lên **Render** bằng **Docker**, tiếp tục sử dụng **Supabase PostgreSQL**, **Supabase Storage** và **Mapbox**. Frontend sẽ được triển khai trên **Vercel** ở giai đoạn sau.

---

## 1. Kiến trúc triển khai

- **Backend**: Spring Boot 4.1.1 (Java 17) đóng gói bằng `Dockerfile` multi-stage, chạy với profile `prod` (`SPRING_PROFILES_ACTIVE=prod`).
- **Database**: Supabase PostgreSQL (Transaction/Session Pooler hiện tại), kiểm tra schema bằng `spring.jpa.hibernate.ddl-auto=validate` (không tự ý sửa bảng hoặc chạy migration khi chưa được phép).
- **Storage**: Supabase Storage (`booking-images`, `booking-videos`, `provider-documents`).
- **Routing / ETA**: Mapbox Directions & Matrix API.
- **Frontend (sau này)**: Vercel (HTTPS), kết nối REST API và WebSocket (`wss://<render-domain>/ws`) cross-origin tới Render.

---

## 2. Cấu hình Web Service trên Render Dashboard

1. Vào **Render Dashboard** → **New +** → **Web Service**.
2. Kết nối repository Backend (`IE104-InternetVaCongNgheWeb-Backend`).
3. Điền các thông số dịch vụ:
   - **Name**: `motofix-backend` (hoặc tên dịch vụ mong muốn).
   - **Region**: Chọn **Singapore** (gần Việt Nam và gần Supabase `ap-northeast-1` Tokyo).
   - **Branch**: `main` (hoặc branch triển khai chính thức).
   - **Root Directory**: Để trống nếu repo root chính là thư mục Backend (nơi chứa `Dockerfile` và `pom.xml`).
   - **Runtime**: **Docker** (Render tự nhận diện `Dockerfile` tại Root Directory).
   - **Instance Type**: **Free** (512 MB RAM, 0.1 CPU) để thử nghiệm, hoặc **Starter** trở lên cho môi trường thật ổn định.
   - **Health Check Path**: `/health`
   - **Auto-Deploy**: Bật nếu muốn tự động build lại khi push lên branch đã chọn (hoặc tắt để deploy thủ công).

> [!NOTE]
> **Lưu ý về Render Free Tier:**
> - Instance Free sẽ tự ngủ (**spin down**) sau ~15 phút không có request; request đầu tiên sau khi ngủ (cold start) có thể mất 30–60 giây.
> - Kết nối WebSocket đang mở sẽ bị ngắt khi instance sleep hoặc restart; client cần tự reconnect và gọi snapshot HTTP (`/api/bookings/active`, `/api/bookings/{id}/messages`) như thiết kế hiện có.

---

## 3. Environment Variables cần cấu hình trên Render

Vào **Environment** → **Environment Variables** trên Render Dashboard và thiết lập các biến sau (không commit `.env` lên Git):

### 3.1. Nhóm bắt buộc

| Biến môi trường | Giá trị khuyến nghị / Mô tả |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` (đã đặt mặc định trong `Dockerfile`, nên khai báo rõ trên Render) |
| `DB_URL` | JDBC URL của Supabase PostgreSQL (ví dụ `jdbc:postgresql://aws-0-ap-northeast-1.pooler.supabase.com:5432/postgres`) |
| `DB_USERNAME` | Username Supabase Postgres |
| `DB_PASSWORD` | Password Supabase Postgres |
| `SUPABASE_URL` | URL project Supabase (`https://<project-ref>.supabase.co`) |
| `SUPABASE_KEY` | Supabase Service Role / API Key phục vụ upload & signed URL |
| `SUPABASE_BUCKET_IMAGES` | `booking-images` |
| `SUPABASE_BUCKET_VIDEOS` | `booking-videos` |
| `JWT_SECRET` | Chuỗi bí mật ngẫu nhiên tối thiểu 32 byte (256-bit) cho HS256 |
| `AUTH_CORS_ALLOWED_ORIGINS` | Origin chính xác của Frontend trên Vercel, phân tách bằng dấu phẩy, **không** có `/` ở cuối (ví dụ `https://motofix.vercel.app`) |
| `BOOKING_OFFER_TTL` | `30m` |
| `MAPBOX_ACCESS_TOKEN` | Mapbox token hợp lệ |

### 3.2. Nhóm Cookie, CORS & WebSocket (Cross-Site Vercel ↔ Render)

- `AUTH_REFRESH_COOKIE_SECURE=true` (mặc định trong `application-prod.properties`)
- `AUTH_REFRESH_COOKIE_SAME_SITE=None` (mặc định trong `application-prod.properties`)
  - Vì Frontend (`*.vercel.app`) và Backend (`*.onrender.com`) nằm ở hai domain khác nhau (**cross-site**), trình duyệt yêu cầu `SameSite=None; Secure` để gửi cookie `motofix_refresh` kèm `POST /api/auth/refresh` và `POST /api/auth/logout`.
  - Mọi request tới `/api/auth/login`, `/api/auth/refresh`, `/api/auth/logout` vẫn bắt buộc header `X-MotoFix-CSRF: 1` theo `SecurityConfig`.
- `WEBSOCKET_HEARTBEAT_SEND_MS=10000`
- `WEBSOCKET_HEARTBEAT_RECEIVE_MS=10000`
  - Render TLS Proxy tự động terminates TLS và forward kết nối `wss://<render-domain>/ws` về container qua HTTP/WS. `application-prod.properties` đã bật `server.forward-headers-strategy=framework`.

### 3.3. Nhóm tùy chọn / tinh chỉnh tài nguyên

| Biến môi trường | Mặc định trong `prod` / `application.properties` |
|---|---|
| `PORT` | Do Render tự động inject (fallback `8080`) |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` | `4` (phù hợp với Supabase Pooler và RAM 512 MB) |
| `SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE` | `1` |
| `SUPABASE_BUCKET_PROVIDER_DOCUMENTS` | `provider-documents` |
| `SUPABASE_SIGNED_URL_TTL_SECONDS` | `120` |
| `BOOKING_SEARCH_WAIT` | `15m` |
| `BOOKING_ROUTE_REFRESH_INTERVAL` | `30s` |
| `PROVIDER_LOCATION_MAX_AGE` | `120s` |
| `PROVIDER_LOCATION_MAX_ACCURACY_M` | `100` |
| `JWT_EXPIRATION` | `900000` (15 phút) |
| `AUTH_REFRESH_LIFETIME` | `30d` |
| `SERVER_TOMCAT_THREADS_MAX`, `SERVER_TOMCAT_MAX_CONNECTIONS` | `50` / `2000` |
| `SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT`, `..._IDLE_TIMEOUT`, `..._MAX_LIFETIME`, `..._KEEPALIVE_TIME`, `..._LEAK_DETECTION_THRESHOLD` | `15000` / `120000` / `300000` / `60000` / `30000` |
| `MAPBOX_ROUTING_PROFILE`, `MAPBOX_CONNECT_TIMEOUT`, `MAPBOX_READ_TIMEOUT`, `MAPBOX_MATRIX_BATCH_SIZE` | `mapbox/driving` / `3s` / `5s` / `24` |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM_NAME` | Chỉ dùng nếu nâng cấp gói Render trả phí mở cổng `587` (xem mục 5) |

---

## 4. Lưu ý Supabase & Tài nguyên Render (512 MB RAM)

- **Schema Validation**: Profile `prod` bật `spring.jpa.hibernate.ddl-auto=validate` và `spring.jpa.show-sql=false`. Ứng dụng sẽ khởi động thất bại ngay nếu schema trên Supabase không khớp entity JPA, giúp bảo vệ dữ liệu thật.
- **HikariCP**: Pool size giữ mức nhỏ (`maximum-pool-size=4`, `minimum-idle=1`, `max-lifetime=300000`, `keepalive-time=60000`) để không làm cạn kết nối của Supabase Pooler.
- **Upload Media (Ảnh/Video tối đa 50 MB)**: `application-prod.properties` đặt `spring.servlet.multipart.file-size-threshold=2MB` và `SupabaseStorageService` truyền stream (`file.getResource()`) thay vì nạp toàn bộ `byte[]` vào heap, tránh lỗi OutOfMemory trên container 512 MB.
- **JVM Memory**: `Dockerfile` đặt `-XX:+UseContainerSupport -XX:MaxRAMPercentage=70.0 -XX:InitialRAMPercentage=35.0` để JVM tôn trọng giới hạn RAM của container.
- **Graceful Shutdown**: `server.shutdown=graceful` với timeout `20s` giúp đóng các request và kết nối DB gọn gàng khi Render redeploy.

---

## 5. Vấn đề Gmail SMTP trên Render Free & Phương án thay thế

- **Hiện trạng**: Render **chặn toàn bộ outbound traffic trên các cổng SMTP `25`, `465`, `587`** đối với gói **Free Web Service**.
- **Ảnh hưởng**: Chức năng gửi OTP quên mật khẩu (`POST /api/auth/forgot-password`) qua `SmtpEmailService` (`smtp.gmail.com:587`) sẽ bị timeout trên Render Free.
- **Phương án xử lý (chưa tự ý thay đổi code nếu chưa được xác nhận)**:
  1. **Phương án 1 (Khuyến nghị cho Render Free)**: Triển khai thêm một implementation mới của interface `com.nhom6.motofix.service.EmailService` (ví dụ `ResendEmailService` hoặc `BrevoEmailService`) gọi HTTP Email API qua cổng `443` (HTTPS không bị chặn trên Render Free), kích hoạt bằng biến môi trường/profile.
  2. **Phương án 2**: Nâng cấp Render Web Service lên gói trả phí (**Starter** trở lên) để mở outbound port `465`/`587` cho Gmail SMTP.

---

## 6. Kiểm thử sau khi deploy lên Render

Thay `<RENDER_URL>` bằng URL thật của service trên Render (ví dụ `https://motofix-backend.onrender.com`) và `<VERCEL_ORIGIN>` bằng domain Frontend:

1. **Health Check**:
   ```bash
   curl -i <RENDER_URL>/health
   ```
   Kỳ vọng: `HTTP/1.1 200`, `Cache-Control: no-store`, body `{"status":"UP"}`.

2. **Kiểm tra Endpoint kiểm thử đã bị tắt trong `prod`**:
   ```bash
   curl -i -X POST <RENDER_URL>/api/test/images
   ```
   Kỳ vọng: `401 Unauthorized` (khi chưa đăng nhập) hoặc `404 Not Found` (ngay cả khi có token ADMIN) vì `TestController` mang `@Profile("!prod")`.

3. **Kiểm tra bảo vệ API**:
   ```bash
   curl -i <RENDER_URL>/api/users/me
   ```
   Kỳ vọng: `401 Unauthorized`.

4. **Kiểm tra CORS Preflight cho Vercel**:
   ```bash
   curl -i -X OPTIONS <RENDER_URL>/api/auth/login \
     -H "Origin: <VERCEL_ORIGIN>" \
     -H "Access-Control-Request-Method: POST" \
     -H "Access-Control-Request-Headers: Content-Type, X-MotoFix-CSRF"
   ```
   Kỳ vọng: `200 OK` với header `Access-Control-Allow-Origin: <VERCEL_ORIGIN>` và `Access-Control-Allow-Credentials: true`.

5. **Kiểm tra WebSocket (`wss://`)**:
   - Từ Frontend trên Vercel (hoặc STOMP client), kết nối tới `wss://<RENDER_DOMAIN>/ws` kèm header `Authorization: Bearer <accessToken>` trong STOMP `CONNECT` frame.
   - Kiểm tra nhận heartbeat mỗi 10 giây và subscribe `/topic/customers/{userId}` hoặc `/topic/bookings/{bookingId}`.
