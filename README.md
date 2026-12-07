# MotoFix Backend

Backend REST API & WebSocket STOMP cho hệ thống cứu hộ xe máy lưu động **MotoFix**, xây dựng bằng **Spring Boot 4.1.1 (Java 17)**, **PostgreSQL + PostGIS (Supabase)** và **Supabase Storage**.

## Yêu cầu môi trường

- **Java**: JDK 17 (`eclipse-temurin:17`)
- **Build tool**: Maven Wrapper (`./mvnw` / `.\mvnw.cmd`)
- **Database**: PostgreSQL 16 + PostGIS (Supabase ở Staging/Production; container `postgis/postgis:16-3.4` trong CI)

## Cấu hình & Biến môi trường

Sao chép `.env.example` sang `.env` khi phát triển cục bộ (không commit `.env` lên Git):

- **Local dev**: `SPRING_PROFILES_ACTIVE=dev` (`application-dev.properties`)
- **Staging (nhánh `develop`)**: `SPRING_PROFILES_ACTIVE=staging` (`application-staging.properties`)
- **Production (nhánh `main`)**: `SPRING_PROFILES_ACTIVE=prod` (`application-prod.properties`, mặc định trong `Dockerfile`)

## Chạy kiểm thử & Build cục bộ

```bash
# 1. Chạy offline unit tests (không cần database)
./mvnw -B test -Dtest=BookingSearchPolicyTests,MapboxServiceUnitTests,OfferServiceUnitTests,ProviderLocationTimezoneTests,RefreshTokenServiceTests,RefreshTokenStompTests,SmtpEmailServiceTests

# 2. Đóng gói JAR
./mvnw -B package -DskipTests
```

## Triển khai Staging, Production & CI/CD

- Hướng dẫn triển khai Render (Docker): [render-deployment.md](docs/motofix/render-deployment.md)
- Hướng dẫn thiết lập Staging (`develop`), Supabase Staging, GitHub Actions CI/CD, Branch Protection & Release `v1.0.0`: [staging-and-cicd.md](docs/motofix/staging-and-cicd.md)
- Script khởi tạo & seed dữ liệu Supabase Staging:
  - [supabase-staging-init.sql](docs/motofix/supabase-staging-init.sql)
  - [supabase-staging-seed.sql](docs/motofix/supabase-staging-seed.sql)
