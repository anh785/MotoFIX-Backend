# MotoFix · Ghi nhận lỗi

## BUG-01 · Báo giá cho phép dòng null đi qua bước kiểm tra dữ liệu

- **Mức độ đề xuất:** Trung bình. Một yêu cầu có dữ liệu sai có thể làm thao tác tạo báo giá lỗi phía máy chủ.
- **Tiền điều kiện:** DTO thật của backend. Để tái hiện ở API, dùng thợ được giao một booking INSPECTING chưa có báo giá.
- **Tái hiện:** Chạy TC-16. Case tạo `CreateQuoteRequest("Kiem tra lop", [null])` và gọi Bean Validation. Ở API, body tương ứng là `{"diagnosis_note":"Kiem tra lop","items":[null]}`.
- **Mong đợi:** Validator báo lỗi tại `items` hoặc phần tử của danh sách. API nên trả 400, không tạo báo giá.
- **Quan sát từ mã nguồn:** `CreateQuoteRequest.items` có `@NotEmpty` và `@Valid`. Danh sách một phần tử null vẫn có kích thước 1 và phần tử chưa có ràng buộc `@NotNull`. Trong `QuoteService.createInitialQuote`, vòng lặp gọi ngay `itemReq.itemType()`.
- **Xác minh:** TC-16 Fail trước khi sửa và Pass ở lần chạy sau trên máy nhóm. Ca này kiểm tra validator.
- **Liên kết:** TC-16, `tests/unit/Th5ValidationTest.java#tc16_nullQuoteLine`.

