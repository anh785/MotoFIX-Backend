# MotoFix · Kế hoạch kiểm thử TH5

**Mục tiêu.** Khách đăng nhập và chấp nhận báo giá sau khi thợ gửi. Khi đến nơi, thợ được giao đơn lập báo giá sửa chữa đầu tiên. Sai ở một trong ba bước có thể chặn khách sử dụng dịch vụ hoặc làm khách thấy sai số tiền.

| Chức năng | Tần suất (1–3) | Thiệt hại (1–3) | Tích | Mức và lý do |
|---|---:|---:|---:|---|
| Đăng nhập | 3 | 3 | 9 | Unit kiểm tra dữ liệu biên. Integration xác minh tài khoản, mật khẩu và JWT. E2E đi từ form thật đến màn hình khách vì lỗi ở bước này chặn cả hai luồng sau. |
| Chấp nhận báo giá | 2 | 3 | 6 | Integration kiểm tra trạng thái lưu trong DB sau khi duyệt và phản hồi khi duyệt lần hai. |
| Tạo báo giá v1 | 2 | 3 | 6 | Unit kiểm tra dòng báo giá và thành tiền hiển thị ở UI V6. Integration kiểm tra tiền, thợ được giao đơn và dữ liệu thực lưu khi INSPECTING. |

Điểm là ước lượng của nhóm. Thang tần suất từ ít dùng đến dùng thường xuyên. Thang thiệt hại từ ảnh hưởng nhỏ đến chặn luồng chính hoặc gây sai số tiền.

**Môi trường.** JUnit 5 + Jakarta Validation, Spring Boot + MockMvc + PostgreSQL trong database test riêng, Node.js và Playwright Chromium. E2E dùng frontend thật trên localhost. Từ gốc backend chạy `python run_th5.py`.

**Phân vai đề xuất.** Điền tên trước khi nộp. Trưởng nhóm ___ chốt rủi ro, tổng hợp log và nộp commit. Bạn ___ phụ trách unit backend và UI. Bạn ___ phụ trách fixture, API và DB test. Bạn ___ phụ trách Chromium và ghi lỗi.

**Ngoài phạm vi.** Sửa báo giá, chọn thợ, thanh toán, chat và tải ảnh thuộc các chức năng khác. Dùng fixture đưa đơn tới INSPECTING để tập trung vào thao tác tạo v1.
