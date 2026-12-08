# MotoFix Backend

Backend REST API & WebSocket STOMP cho hệ thống **MotoFix — Cứu hộ & sửa chữa xe máy lưu động theo thời gian thực**, xây dựng bằng **Java 17**, **Spring Boot 4.1.1**, **PostgreSQL + PostGIS (Supabase)** và **Supabase Storage**.

---

## 1. Giới thiệu & Chức năng chính

- **Xác thực & Quản lý phiên (`AuthController`, `UserController`)**:
  - Đăng ký, đăng nhập JWT, làm mới phiên qua Refresh Token cookie `HttpOnly` (`motofix_refresh`) có cơ chế rotation & phát hiện reuse, thu hồi phiên khi đăng xuất/đổi mật khẩu/khóa tài khoản, chuyển đổi vai trò (`CUSTOMER` ↔ `PROVIDER`), quên mật khẩu qua email OTP.
- **Đơn cứu hộ, Điều phối & Báo giá (`BookingController`, `ChatController`, `MediaController`)**:
  - Tạo đơn cứu hộ kèm ảnh/video (Supabase Storage), phân phối offer cho thợ theo khoảng cách thực tế (PostGIS + Mapbox Matrix) qua 3 vòng tìm kiếm (`3 km` → `6 km` → `10 km`), khách hàng chọn thợ.
  - Máy trạng thái đầy đủ: `SEARCHING` → `SELECTED_PROVIDER` → `PROVIDER_EN_ROUTE` → `INSPECTING` → `AWAITING_QUOTE_APPROVAL` → `IN_PROGRESS` → `WAITING_PAYMENT` → `COMPLETED` / `CANCELLED`.
  - Lập báo giá chính thức, điều chỉnh/rollback theo phiên bản (`v1`, `v2`...), chat realtime, xác nhận thanh toán và đánh giá (trong 168 giờ).
- **Hồ sơ Thợ, GPS & Quản trị (`ProviderController`, `AdminProviderController`)**:
  - Đăng ký hồ sơ thợ, upload giấy tờ riêng tư (`provider-documents`) xem qua **Signed URL** (`120s`), cập nhật GPS realtime (PostGIS `extensions.geography`), tính tuyến đường Mapbox, thống kê doanh thu, và Admin duyệt/từ chối hồ sơ thợ.

---

## 2. Công nghệ & Cấu trúc thư mục

- **Core**: Java `17`, Spring Boot `4.1.1` (WebMVC, WebSocket STOMP, Data JPA, Security, OAuth2 Resource Server, Validation, Mail)
- **Database & Spatial**: PostgreSQL `16` + PostGIS (`extensions.geography`), Hibernate `7`, HikariCP
- **Libraries**: JJWT `0.12.6`, MapStruct `1.5.5.Final`, Lombok, `springboot4-dotenv` `5.1.0`
- **Build & Test**: Maven Wrapper (`mvnw` / `mvnw.cmd`), JUnit 5, Spring Boot Test, JaCoCo `0.8.12`, Docker (`Dockerfile` multi-stage)

```text
IE104-InternetVaCongNgheWeb-Backend/
├── .github/workflows/ci.yml              # GitHub Actions CI (Unit + Ephemeral PostGIS Integration + Package)
├── docs/
│   ├── diagrams/                         # Thư mục lưu sơ đồ ERD, Sequence, Deployment
│   └── motofix/
│       ├── api-contract.md               # Hợp đồng REST API & WebSocket STOMP
│       ├── database-and-security.md      # Mô tả 15 bảng, migration, Storage & bảo mật
│       ├── render-deployment.md          # Triển khai Docker lên Render
│       ├── staging-and-cicd.md           # Quy trình Staging, CI/CD, Branch Protection & Release
│       ├── supabase-staging-init.sql     # SQL khởi tạo schema, trigger, RLS, bucket Staging/CI
│       ├── supabase-staging-seed.sql     # SQL seed tài khoản & dữ liệu test Staging
│       └── troubleshooting.md            # Xử lý lỗi CORS, Refresh Token, GPS, WS, PostGIS CI
├── render.yaml                           # Render Blueprint cho Staging (develop)
├── Dockerfile                            # Multi-stage Docker build (Java 17, profile prod)
├── pom.xml                               # Maven + JaCoCo 0.8.12
└── src/
    ├── main/java/com/nhom6/motofix/      # config, controller, dto, entity, enums, exception, job, mapper, repository, security, service, websocket
    ├── main/resources/                   # application.properties, -dev, -staging, -prod, db/migration/
    └── test/java/com/nhom6/motofix/      # 37 test classes (366 tests)
```

---

## 3. Yêu cầu môi trường phát triển (Windows)

- **JDK**: `17` (Oracle JDK 17 / Eclipse Temurin 17)
- **Docker Desktop**: Dùng để chạy PostgreSQL + PostGIS (`postgis/postgis:16-3.4`) cho kiểm thử cục bộ/CI mà không chạm Database Production.
- **Tài khoản dịch vụ**: Supabase (PostgreSQL + Storage), Mapbox (`MAPBOX_ACCESS_TOKEN`), Gmail App Password nếu test gửi mail local.

---

## 4. Cài đặt, Cấu hình ENV & Chạy Local (Windows PowerShell)

```powershell
# 1. Clone repository
git clone https://github.com/qtrong0205/IE104-InternetVaCongNgheWeb-Backend.git
cd IE104-InternetVaCongNgheWeb-Backend

# 2. Tạo file .env từ mẫu (không commit .env lên Git)
Copy-Item .env.example .env

# 3. Chạy ở chế độ dev (cổng 8080) sau khi điền DB_URL, SUPABASE_*, JWT_SECRET (Base64 >= 32 byte)...
.\mvnw.cmd spring-boot:run
```

### Cấu hình dịch vụ bên ngoài
- **Supabase & Storage**: Tạo 3 bucket `booking-images` (public), `booking-videos` (public), `provider-documents` (private) — tự động khởi tạo nếu chạy [supabase-staging-init.sql](docs/motofix/supabase-staging-init.sql). Dùng `SUPABASE_URL` và `service_role` key cho `SUPABASE_KEY` (chỉ cấu hình ở Backend).
- **Mapbox**: Khai báo `MAPBOX_ACCESS_TOKEN` ở Backend cho API `/api/bookings/{id}/route` và tính ma trận khoảng cách.
- **SMTP**: Cấu hình `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`. *(Lưu ý: Render Free chặn cổng outbound SMTP 25/465/587 — xem [render-deployment.md](docs/motofix/render-deployment.md).)*

---

## 5. Liên kết Hệ thống & Tài khoản Demo

Hệ thống tách biệt hoàn toàn **2 project Vercel** (Production gắn `main`, Staging gắn `develop`), **2 service Render** và **2 project Supabase** riêng biệt:

| Thành phần | Production (`main`) | Staging (`develop`) |
|---|---|---|
| **GitHub Backend** | https://github.com/qtrong0205/IE104-InternetVaCongNgheWeb-Backend (`main`) | https://github.com/qtrong0205/IE104-InternetVaCongNgheWeb-Backend (`develop`) |
| **GitHub Frontend** | https://github.com/anh785/MotoFIX-Frontend (`main`) | https://github.com/anh785/MotoFIX-Frontend (`develop`) |
| **Render Backend** | `https://motofix-backend-8jjr.onrender.com` | `[Cần bổ sung URL Render Staging]` |
| **Vercel Frontend** | `[Cần bổ sung URL Vercel Production]` | `[Cần bổ sung URL Vercel Staging]` |

| Vai trò | Môi trường | Email | Mật khẩu |
|---|---|---|---|
| **Customer** | Staging (`develop`) | `customer@staging.motofix.test` | `Staging@123` |
| **Provider** | Staging (`develop`) | `provider@staging.motofix.test` | `Staging@123` |
| **Admin** | Staging (`develop`) | `admin@staging.motofix.test` | `Staging@123` |
| **Production Demo** | Production (`main`) | `[Cần bổ sung tài khoản Production đã xác minh]` | `[Không lưu mật khẩu thật trên Git]` |

---

## 6. Kiểm thử, JaCoCo Coverage, Build & CI/CD

```powershell
# 1. Chạy offline unit tests (không cần database)
.\mvnw.cmd -B test "-Dtest=BookingSearchPolicyTests,MapboxServiceUnitTests,OfferServiceUnitTests,ProviderLocationTimezoneTests,RefreshTokenServiceTests,RefreshTokenStompTests,SmtpEmailServiceTests"

# 2. Chạy toàn bộ 366 tests + JaCoCo + FE E2E trên Docker PostGIS độc lập (không chạm DB Production)
powershell -ExecutionPolicy Bypass -File ..\MotoFIX-Frontend\scripts\run-final-testing.ps1 -Mode Backend

# 3. Đóng gói JAR
.\mvnw.cmd -B package -DskipTests
```

- **Báo cáo JaCoCo**: `target/site/jacoco/index.html` (**86.38%** Instruction, **88.14%** Line, **96.53%** Class trên `366/366` tests PASS).
- **CI/CD ([.github/workflows/ci.yml](.github/workflows/ci.yml))**: Tự động chạy khi `push`/`PR` vào `main` & `develop`, khởi tạo database `motofix_ci` sạch từ `template0` trong `postgis/postgis:16-3.4`, verify `extensions.geography`, trigger, GIST index, RLS, sinh `JWT_SECRET` Base64 bằng `openssl rand -base64 64`, chạy unit + integration tests (`AUTH_TEST_DB_URL`) và build JAR.

---

## 7. Tài liệu kỹ thuật liên quan

- [api-contract.md](docs/motofix/api-contract.md) — Hợp đồng REST API & WebSocket STOMP
- [database-and-security.md](docs/motofix/database-and-security.md) — Thiết kế Database, Migration, Storage & Bảo mật
- [render-deployment.md](docs/motofix/render-deployment.md) — Triển khai Render Docker Production
- [staging-and-cicd.md](docs/motofix/staging-and-cicd.md) — Thiết lập Staging, Vercel/Render/Supabase tách biệt & Release `v1.0.0`
- [troubleshooting.md](docs/motofix/troubleshooting.md) — Xử lý lỗi CORS, Refresh Token, GPS, WebSocket & PostGIS CI
- [FINAL_TESTING_REPORT.md](../MotoFIX-Frontend/docs/final-testing/FINAL_TESTING_REPORT.md) — Báo cáo kiểm thử cuối & Bảng UAT
- [docs/diagrams/README.md](docs/diagrams/README.md) — Danh mục sơ đồ kỹ thuật
