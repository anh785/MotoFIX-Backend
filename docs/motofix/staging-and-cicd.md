# Hướng dẫn Thiết lập Môi trường Staging, CI/CD & Phát hành MotoFix

Tài liệu này mô tả quy trình tách biệt hoàn toàn **Staging (`develop`)** và **Production (`main`)** cho cả `MotoFIX-Frontend` (dùng **2 project Vercel riêng biệt**) và `IE104-InternetVaCongNgheWeb-Backend` (dùng **2 service Render** + **2 project Supabase** riêng biệt), kèm pipeline GitHub Actions CI/CD và quy tắc phát hành `v1.0.0`.

---

## 1. Quy trình Git Branch & Môi trường

| Nhánh | Môi trường | Frontend (2 Project Vercel riêng) | Backend (2 Service Render riêng) | Database & Storage (2 Project Supabase riêng) | Google Analytics 4 |
|---|---|---|---|---|---|
| `feature/*` | Local Dev | `localhost:5173` | `localhost:8080` (`dev`) | Supabase Dev / Docker PostGIS | Tắt mặc định (`VITE_GA_ENABLE_IN_DEV=false`) |
| `develop` | **Staging** | **Project Vercel Staging** (nhánh `develop`) | **Render Staging** `motofix-backend-staging` (`SPRING_PROFILES_ACTIVE=staging`) | **Supabase Staging riêng** | **Tắt** (`VITE_GA_MEASUREMENT_ID` để trống + hostname guard) |
| `main` | **Production** | **Project Vercel Production** (nhánh `main`) | **Render Production** `motofix-backend` (`SPRING_PROFILES_ACTIVE=prod`) | **Supabase Production** | **Bật** (`VITE_GA_MEASUREMENT_ID=G-...`) |

Nguyên tắc:
- Mọi tính năng mới đi từ `feature/*` → Pull Request vào `develop` → kiểm thử trên **Staging** → Pull Request từ `develop` vào `main` → phát hành **Production** và gắn tag `v1.x.x`.
- Không push trực tiếp vào `main` hoặc `develop`.

---

## 2. Khởi tạo Supabase Staging (Tách biệt hoàn toàn Production)

1. Vào **Supabase Dashboard** → **New Project** → đặt tên ví dụ `motofix-staging`, chọn region **Tokyo (`ap-northeast-1`)** hoặc **Singapore (`ap-southeast-1`)**.
2. Mở **SQL Editor** trên project **Staging** vừa tạo (kiểm tra kỹ project ref trên thanh URL để không nhầm với Production):
   - Chạy toàn bộ file [`supabase-staging-init.sql`](./supabase-staging-init.sql) để tạo:
     - Extensions (`postgis`, `pgcrypto`) trong schema `extensions`.
     - Toàn bộ 15 bảng (`roles`, `users`, `user_roles`, `auth_sessions`, `auth_refresh_tokens`, `customer_vehicles`, `provider_profile`, `provider_locations`, `bookings`, `booking_media`, `booking_offers`, `repair_quotes`, `repair_quote_items`, `reviews`, `chat_messages`), khóa ngoại, `CHECK` constraints và index (kể cả GIST index).
     - Các function & trigger (`sync_provider_profile_location_geography`, `sync_provider_location_geography`, `revoke_sessions_on_account_lock`).
     - Bật **Row Level Security (RLS)** trên toàn bộ 15 bảng public.
     - Tạo 3 Storage buckets (`booking-images` public, `booking-videos` public, `provider-documents` private) và policy đọc public cho ảnh/video booking.
3. Chạy tiếp file [`supabase-staging-seed.sql`](./supabase-staging-seed.sql) để tạo 3 role (`CUSTOMER`, `PROVIDER`, `ADMIN`) và 3 tài khoản test Staging (mật khẩu mặc định `Staging@123`):
   - Admin: `admin@staging.motofix.test`
   - Customer: `customer@staging.motofix.test` (kèm 1 xe mẫu)
   - Provider (đã duyệt & đang hoạt động): `provider@staging.motofix.test`
4. Lấy thông tin kết nối của **Supabase Staging** tại **Project Settings**:
   - **Database**: Session/Transaction Pooler JDBC URL (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`).
   - **API / Storage**: `SUPABASE_URL` và `service_role` key (`SUPABASE_KEY`).

---

## 3. Cấu hình Render Staging (`IE104-InternetVaCongNgheWeb-Backend`)

Repository Backend đã có sẵn [`render.yaml`](../../render.yaml) và profile [`application-staging.properties`](../../src/main/resources/application-staging.properties).

1. Trên **Render Dashboard**, tạo Web Service mới tên `motofix-backend-staging` (hoặc dùng Blueprint từ `render.yaml`), kết nối nhánh **`develop`**, Runtime **Docker**, Health Check Path **`/health`**.
2. Tại **Settings → Build & Deploy**:
   - Đặt **Auto-Deploy** = **`After CI Checks Pass`** (hoặc **`Off`** nếu dùng Render Deploy Hook sau khi GitHub Actions pass).
3. Tại **Environment**, cấu hình các biến môi trường riêng cho **Staging** (tuyệt đối không dùng chung với Production):

| Biến môi trường | Giá trị cho **Render Staging (`develop`)** | Lưu ý tách biệt với Production |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `staging` | Dùng `application-staging.properties` |
| `DB_URL` | JDBC URL của **Supabase Staging** | Không dùng DB Production |
| `DB_USERNAME` | Username của **Supabase Staging** | Riêng biệt |
| `DB_PASSWORD` | Password của **Supabase Staging** | Riêng biệt |
| `SUPABASE_URL` | `https://<staging-ref>.supabase.co` | Project Supabase Staging |
| `SUPABASE_KEY` | `service_role` key của **Supabase Staging** | Riêng biệt |
| `SUPABASE_BUCKET_IMAGES` | `booking-images` | Bucket trên Staging |
| `SUPABASE_BUCKET_VIDEOS` | `booking-videos` | Bucket trên Staging |
| `SUPABASE_BUCKET_PROVIDER_DOCUMENTS` | `provider-documents` | Bucket trên Staging |
| `JWT_SECRET` | Chuỗi random >= 32 byte **riêng cho Staging** | Khác hoàn toàn `JWT_SECRET` Production |
| `AUTH_REFRESH_COOKIE_SECURE` | `true` | Cross-origin HTTPS |
| `AUTH_REFRESH_COOKIE_SAME_SITE` | `None` | Cross-origin Vercel Preview ↔ Render |
| `AUTH_CORS_ALLOWED_ORIGINS` | URL Vercel Preview cố định của nhánh `develop` (ví dụ `https://motofix-frontend-git-develop-<user>.vercel.app`), không có `/` cuối | Không trỏ domain Production |
| `BOOKING_OFFER_TTL` | `30m` | Giống cấu hình nghiệp vụ |
| `MAPBOX_ACCESS_TOKEN` | Token Mapbox (có thể dùng token riêng cho Staging) | Không bắt buộc chung |

---

## 4. Cấu hình Vercel Preview (`develop`) & Production (`main`) (`MotoFIX-Frontend`)

- File `vercel.json` đã bỏ rule rewrite `/api/*` hardcode về Backend Production, chỉ giữ SPA fallback `/(.*) -> /index.html` và cache headers.
- Trong **Vercel Project Settings → Environment Variables**, tách rõ từng biến theo **Environment**:

| Biến môi trường | **Production (`main`)** | **Preview (`develop` / Staging)** |
|---|---|---|
| `VITE_API_BASE_URL` | `https://<render-prod>.onrender.com/api` (hoặc `/api` nếu dùng reverse proxy cùng domain) | `https://motofix-backend-staging.onrender.com/api` |
| `VITE_WS_URL` | `wss://<render-prod>.onrender.com/ws` | `wss://motofix-backend-staging.onrender.com/ws` |
| `VITE_MAPBOX_ACCESS_TOKEN` | `pk.*` (giới hạn Allowed URLs Production) | `pk.*` (giới hạn Allowed URLs Preview/Staging) |
| `VITE_GA_MEASUREMENT_ID` | `G-XXXXXXXXXX` (GA4 Production thật) | **Để trống** (hoặc không khai báo) |
| `VITE_GA_ALLOWED_HOSTS` | `<production-domain>` (ví dụ `motofix.vercel.app`) | **Để trống** |
| `VITE_GA_ENABLE_IN_DEV` | `false` | `false` |
| `VITE_GA_DEBUG` | `false` | `false` |

> **Cơ chế bảo vệ GA4 trên Staging:** Ngoài việc để trống `VITE_GA_MEASUREMENT_ID` ở Vercel Preview, service `src/services/analytics.ts` cũng tự chặn mọi domain chứa `staging`, `stage`, `preview`, `dev`, `test` và mọi Vercel branch preview có `-git-` (ví dụ `*-git-develop-*.vercel.app`).

### Deploy chỉ sau khi CI thành công trên Vercel & Render
- **Render**: Bật **Auto-Deploy: After CI Checks Pass** trong Render Dashboard → Settings (Render sẽ đợi GitHub Actions `Backend CI` pass trên commit đó trước khi build Docker).
- **Vercel**: Trong **Vercel Project Settings → Git**, hoặc dùng **Ignored Build Step** / GitHub Deployment Protection Rules (bật **Deployment Checks** yêu cầu workflow `Frontend CI` pass trước khi promote/deploy).

---

## 5. GitHub Actions CI/CD & Quản lý Secrets

1. **Frontend CI** (`MotoFIX-Frontend/.github/workflows/ci.yml`):
   - Chạy trên `push` và `pull_request` vào `main`, `develop`.
   - Các bước: `npm ci` → `npm run typecheck` → `npm run lint` → `npx vitest run --maxWorkers=2` → `npm run build`.
2. **Backend CI** (`IE104-InternetVaCongNgheWeb-Backend/.github/workflows/ci.yml`):
   - Chạy trên `push` và `pull_request` vào `main`, `develop`.
   - Job `unit-tests`: chạy toàn bộ pure unit tests không cần database trên Java 17.
   - Job `integration-tests-and-package`: khởi tạo container PostgreSQL + PostGIS tạm thời (`postgis/postgis:16-3.4`), nạp schema từ `docs/motofix/supabase-staging-init.sql`, chạy các integration tests (`ProductionDeploymentTests`, `RefreshTokenPostgresTests`, `RefreshTokenHttpTests`, `AuthAndUserWorkflowTests`, `CustomerVehicleWorkflowTests`) và đóng gói `./mvnw -B package -DskipTests`.
   - **Tuyệt đối không kết nối Database Production trong CI.**
3. **Quản lý Secrets**:
   - Toàn bộ secret (`DB_PASSWORD`, `SUPABASE_KEY`, `JWT_SECRET`, `MAPBOX_ACCESS_TOKEN`) chỉ lưu trên **Render Dashboard** và **Vercel Dashboard**, không hardcode trong repository hay GitHub Actions YAML.

---

## 6. Branch Protection & Tạo Release Tag `v1.0.0`

### 6.1. Thiết lập Branch Protection trên GitHub (cho cả 2 repo FE & BE)
Vào **GitHub Repository → Settings → Branches → Add branch protection rule**:
1. Áp dụng cho nhánh **`main`** (và lặp lại cho **`develop`**):
   - Bật **Require a pull request before merging** (khuyến nghị `Require approvals: 1`).
   - Bật **Require status checks to pass before merging**:
     - Trên repo **FE**: chọn check `Typecheck, Lint, Unit Tests & Build`.
     - Trên repo **BE**: chọn check `Pure Unit Tests (Java 17)` và `Integration Tests (Ephemeral PostGIS) & Package`.
   - Bật **Require branches to be up to date before merging**.
   - Tắt **Allow force pushes** và **Allow deletions**.

### 6.2. Tạo Release Tag `v1.0.0` sau khi kiểm thử Staging đạt
Sau khi PR từ `develop` vào `main` đã pass CI và được merge:
```bash
git checkout main
git pull origin main
git tag -a v1.0.0 -m "MotoFix v1.0.0 - Production Release"
git push origin v1.0.0
```
Sau đó trên GitHub → **Releases → Draft a new release** → chọn tag `v1.0.0` để lưu biên bản phát hành chính thức.

---

## 7. Tài liệu liên quan

- [database-and-security.md](./database-and-security.md) — Schema 15 bảng, migration, Storage & bảo mật
- [troubleshooting.md](./troubleshooting.md) — Hướng dẫn xử lý lỗi CORS, Refresh Token, GPS, WebSocket & PostGIS CI
- [FINAL_TESTING_REPORT.md](../../../MotoFIX-Frontend/docs/final-testing/FINAL_TESTING_REPORT.md) — Báo cáo kiểm thử cuối & Bảng UAT
