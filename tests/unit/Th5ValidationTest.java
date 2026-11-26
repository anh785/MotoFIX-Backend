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
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();

    @AfterAll static void closeValidator() { FACTORY.close(); }

    private Set<String> invalidFields(Object input) {
        return FACTORY.getValidator().validate(input).stream()
                .map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }

    private CreateQuoteRequest quote(int quantity, String price) {
        return new CreateQuoteRequest("Kiem tra lop", List.of(new CreateQuoteItemRequest(
                QuoteItemType.PART, "Lop xe", quantity, new BigDecimal(price), null)));
    }

    @Test void tc01_emptyPassword() {
        assertEquals(Set.of("password"), invalidFields(new LoginRequest("a@example.test", "")));
    }
    @Test void tc02_oneCharacterPassword() {
        assertEquals(Set.of(), invalidFields(new LoginRequest("a@example.test", "x")));
    }
    @Test void tc03_invalidEmail() {
        assertEquals(Set.of("email"), invalidFields(new LoginRequest("abc", "12345678")));
    }
    @Test void tc04_emptyItems() {
        assertEquals(Set.of("items"), invalidFields(new CreateQuoteRequest("Test", List.of())));
    }
    @Test void tc05_blankDiagnosis() {
        assertEquals(Set.of("diagnosisNote"), invalidFields(new CreateQuoteRequest(" ", quote(1, "0").items())));
    }
    @Test void tc06_freeItem() {
        assertEquals(Set.of(), invalidFields(quote(1, "0")));
    }
    @Test void tc07_zeroQuantity() {
        assertEquals(Set.of("items[0].quantity"), invalidFields(quote(0, "50000")));
    }
    @Test void tc08_negativePrice() {
        assertEquals(Set.of("items[0].unitPrice"), invalidFields(quote(1, "-1")));
    }

    @Test void tc16_nullQuoteLine() {
        var request = new CreateQuoteRequest("Kiem tra lop",
                java.util.Collections.singletonList(null));
        // A quote line must describe actual work or a part.
        org.junit.jupiter.api.Assertions.assertTrue(
                invalidFields(request).stream().anyMatch(path -> path.startsWith("items")),
                "A null line must produce a validation error on items");
    }
}
