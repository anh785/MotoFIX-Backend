# MotoFix · Bảng test case

Mỗi dòng ứng với một test tự động. Cột thực tế và trạng thái lấy từ lần chạy gần nhất bằng `python run_th5.py`. Dấu — nghĩa là chưa có kết quả. Khi nộp, đối chiếu từng dòng với log, bổ sung giá trị thực tế nếu có sai lệch.

| ID | Chức năng | Mức | Kỹ thuật | Tiền điều kiện | Dữ liệu vào | Bước thực hiện | Kết quả mong đợi | Kết quả thực tế | Trạng thái |
|---|---|---|---|---|---|---|---|---|---|
| TC-01 | Đăng nhập | Unit | Giá trị biên | Email hợp lệ | Mật khẩu rỗng (0 ký tự) | Validate LoginRequest | Chỉ password vi phạm | tc01_emptyPassword | Pass |
| TC-02 | Đăng nhập | Unit | Giá trị biên | Email hợp lệ | Mật khẩu x (1 ký tự) | Validate LoginRequest | 0 vi phạm DTO; bước so khớp mật khẩu thuộc service | tc02_oneCharacterPassword | Pass |
| TC-03 | Đăng nhập | Unit | Phân vùng tương đương | Mật khẩu có giá trị | Email abc | Validate LoginRequest | Chỉ email vi phạm | tc03_invalidEmail | Pass |
| TC-04 | Tạo báo giá | Unit | Giá trị biên | Có chẩn đoán | 0 dòng | Validate DTO | Chỉ items vi phạm | tc04_emptyItems | Pass |
| TC-05 | Tạo báo giá | Unit | Phân vùng tương đương | Có dòng hợp lệ | Chẩn đoán toàn khoảng trắng | Validate DTO | Chỉ diagnosisNote vi phạm | tc05_blankDiagnosis | Pass |
| TC-06 | Tạo báo giá | Unit | Giá trị biên | Có chẩn đoán và tên linh kiện | SL 1, giá 0 | Validate cả quote và dòng con | 0 vi phạm | tc06_freeItem | Pass |
| TC-07 | Tạo báo giá | Unit | Giá trị biên | Một dòng PART | SL 0, giá 50.000 | Validate cả quote | Chỉ items[0].quantity vi phạm | tc07_zeroQuantity | Pass |
| TC-08 | Tạo báo giá | Unit | Giá trị biên | Một dòng PART | SL 1, giá −1 | Validate cả quote | Chỉ items[0].unitPrice vi phạm | tc08_negativePrice | Pass |
| TC-09 | Tạo báo giá | Unit | Phân vùng tương đương | Hàm hiển thị dòng của UI V6 | 2 ruột xe × 35.000 | Gọi quoteItems và kiểm tra HTML | Có Ruột xe, Linh kiện · SL 2, thành tiền 70.000đ | Xem TAP TC-09 | Pass |
| TC-10 | Đăng nhập | Integration | Phân vùng tương đương | User active riêng trong DB | Email và mật khẩu đúng | POST /api/auth/login; xác minh JWT | 200; Bearer; token hợp lệ cho đúng ID; đúng email; user không có passwordHash | tc10_login | Pass |
| TC-11 | Đăng nhập | Integration | Phân vùng tương đương | User active riêng trong DB | Đúng email, sai mật khẩu | POST /api/auth/login | 401; message Invalid email or password; không có accessToken | tc11_wrongPassword | Pass |
| TC-12 | Chấp nhận báo giá | Integration | Chuyển trạng thái | Chủ đơn, INSPECTING, v1 PENDING | Lần duyệt đầu | POST accept, đọc lại DB | 200, quote ACCEPTED, booking IN_PROGRESS | tc12_acceptOnce | Pass |
| TC-13 | Chấp nhận báo giá | Integration | Giá trị biên | Chủ đơn, v1 PENDING mới | 1 rồi 2 lần duyệt cùng báo giá | POST accept hai lần | 200 rồi 409, DB vẫn ACCEPTED | tc13_acceptTwice | Pass |
| TC-14 | Tạo báo giá | Integration | Bảng quyết định | Booking INSPECTING; đúng thợ; chưa có v1 | PART 2 × 35.000; LABOR 1 × 20.000 | POST /api/bookings/{id}/quotes; đọc lại quote và items từ DB | 201, v1, PENDING, đúng booking; hai dòng 70.000 và 20.000; tổng 90.000 | tc14_quote | Pass |
| TC-15 | Đăng nhập | E2E | Chuyển trạng thái | Trình duyệt phiên mới; tài khoản khách test; FE và BE đang chạy | Email và mật khẩu đúng | Điền form, bấm đăng nhập, chờ API và màn hình khách | API thật trả 200, đúng email và có token; đúng URL và nhãn trang đã cấu hình | Xem log Chromium TC-15 | Pass |
| TC-16 | Tạo báo giá | Unit | Đoán lỗi | Có nội dung chẩn đoán | items chứa đúng một phần tử null | Validate CreateQuoteRequest | Có ít nhất một vi phạm thuộc items | tc16_nullQuoteLine | Pass |
