# Sơ đồ Kỹ thuật Backend (`docs/diagrams/`)

Thư mục này dùng để lưu các sơ đồ thiết kế hệ thống phục vụ báo cáo đồ án và nghiệm thu cuối kỳ (định dạng `.png`, `.svg` hoặc `.drawio`).

## Danh sách sơ đồ đề xuất bổ sung

| STT | Tên tệp đề xuất | Nội dung mô tả | Trạng thái |
|---|---|---|---|
| 1 | `01-erd-motofix-15-tables.png` | Sơ đồ ERD đầy đủ 15 bảng (`users`, `auth_sessions`, `provider_profile`, `provider_locations`, `bookings`, `booking_offers`, `repair_quotes`, `reviews`, `chat_messages`...) | `[Cần bổ sung hình vẽ]` |
| 2 | `02-booking-state-machine.png` | Máy trạng thái đơn cứu hộ (`SEARCHING` → `SELECTED_PROVIDER` → `PROVIDER_EN_ROUTE` → `INSPECTING` → `AWAITING_QUOTE_APPROVAL` → `IN_PROGRESS` → `WAITING_PAYMENT` → `COMPLETED` / `CANCELLED`) | `[Cần bổ sung hình vẽ]` |
| 3 | `03-sequence-rescue-and-quote.png` | Sequence Diagram luồng tạo đơn → Mapbox/PostGIS tìm thợ → WebSocket offer → Báo giá nhiều phiên bản → Thanh toán | `[Cần bổ sung hình vẽ]` |
| 4 | `04-auth-refresh-rotation-flow.png` | Sequence Diagram JWT Access Token (RAM) + `HttpOnly` Refresh Token Rotation + `BroadcastChannel` đa tab | `[Cần bổ sung hình vẽ]` |
| 5 | `05-deployment-architecture.png` | Sơ đồ triển khai 2 Vercel + 2 Render + 2 Supabase + GitHub Actions CI/CD | `[Cần bổ sung hình vẽ]` |
