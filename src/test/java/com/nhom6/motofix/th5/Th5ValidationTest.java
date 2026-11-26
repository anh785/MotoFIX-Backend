package com.nhom6.motofix.th5;

import com.nhom6.motofix.dto.request.*;
import com.nhom6.motofix.enums.QuoteItemType;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.assertEquals;

class Th5ValidationTest {
    // Dùng Jakarta Bean Validation để kiểm tra trực tiếp các ràng buộc trên DTO.
    // Vì chỉ kiểm tra dữ liệu đầu vào nên các ca này chạy không cần API hay database.
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();

    // Đóng factory sau khi chạy xong tất cả các ca trong lớp.
    @AfterAll static void closeValidator() { FACTORY.close(); }

    private Set<String> invalidFields(Object input) {
        // Lấy đường dẫn của từng trường vi phạm, ví dụ items[0].quantity.
        // Dùng Set để so sánh đúng tập trường lỗi mà không phụ thuộc vào thứ tự.
        return FACTORY.getValidator().validate(input).stream()
                .map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }

    private CreateQuoteRequest quote(int quantity, String price) {
        // Tạo báo giá mẫu có một dòng linh kiện. Các ca test có thể thay
        // số lượng hoặc đơn giá trong khi giữ các dữ liệu khác hợp lệ.
        return new CreateQuoteRequest("Kiem tra lop", List.of(new CreateQuoteItemRequest(
                QuoteItemType.PART, "Lop xe", quantity, new BigDecimal(price), null)));
    }

    @Test void tc01_emptyPassword() {
        // TC-01: Mật khẩu rỗng có 0 ký tự. Chỉ trường password phải bị báo lỗi.
        assertEquals(Set.of("password"), invalidFields(new LoginRequest("a@example.test", "")));
    }

    @Test void tc02_oneCharacterPassword() {
        // TC-02: Mật khẩu "x" có 1 ký tự nên đạt điều kiện không được để trống.
        // Ca này chỉ xác nhận DTO chấp nhận dữ liệu. Việc so khớp mật khẩu xảy ra khi đăng nhập.
        assertEquals(Set.of(), invalidFields(new LoginRequest("a@example.test", "x")));
    }

    @Test void tc03_invalidEmail() {
        // TC-03: "abc" thuộc nhóm email sai định dạng.
        // Giữ mật khẩu có giá trị để xác nhận lỗi chỉ nằm ở email.
        assertEquals(Set.of("email"), invalidFields(new LoginRequest("abc", "12345678")));
    }

    @Test void tc04_emptyItems() {
        // TC-04: Báo giá cần ít nhất một hạng mục. Danh sách 0 dòng phải bị từ chối.
        assertEquals(Set.of("items"), invalidFields(new CreateQuoteRequest("Test", List.of())));
    }

    @Test void tc05_blankDiagnosis() {
        // TC-05: Chẩn đoán chỉ chứa dấu cách được xem là trống.
        // Dòng linh kiện hợp lệ nên chỉ trường diagnosisNote bị báo lỗi.
        assertEquals(Set.of("diagnosisNote"), invalidFields(new CreateQuoteRequest(" ", quote(1, "0").items())));
    }

    @Test void tc06_freeItem() {
        // TC-06: Số lượng 1 và đơn giá 0 đều nằm ở biên hợp lệ.
        // Set rỗng nghĩa là validator không phát hiện trường nào vi phạm.
        assertEquals(Set.of(), invalidFields(quote(1, "0")));
    }

    @Test void tc07_zeroQuantity() {
        // TC-07: Số lượng 0 thấp hơn mức tối thiểu là 1.
        // items[0] chỉ dòng linh kiện đầu tiên trong danh sách.
        assertEquals(Set.of("items[0].quantity"), invalidFields(quote(0, "50000")));
    }

    @Test void tc08_negativePrice() {
        // TC-08: Đơn giá -1 thấp hơn mức tối thiểu là 0.
        // Giữ số lượng ở mức hợp lệ để chỉ kiểm tra lỗi đơn giá.
        assertEquals(Set.of("items[0].unitPrice"), invalidFields(quote(1, "-1")));
    }

    @Test void tc16_nullQuoteLine() {
        // TC-16: Danh sách có một phần tử nên vượt qua kiểm tra @NotEmpty.
        // Phần tử lại là null, vì vậy cần @NotNull trên từng phần tử của danh sách.
        // Dùng singletonList vì nó cho phép tạo danh sách chứa null.
        var request = new CreateQuoteRequest("Kiem tra lop",
                java.util.Collections.singletonList(null));

        // Chỉ cần xác nhận có lỗi thuộc items hoặc một phần tử của items.
        org.junit.jupiter.api.Assertions.assertTrue(
                invalidFields(request).stream().anyMatch(path -> path.startsWith("items")),
                "A null line must produce a validation error on items");
    }
}