package com.nhom6.motofix.th5;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.entity.*;
import com.nhom6.motofix.enums.*;
import com.nhom6.motofix.repository.*;
import com.nhom6.motofix.security.JwtService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import java.util.Map;
import java.util.UUID;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${TH5_DB_URL}", "spring.datasource.username=${TH5_DB_USER}",
        "spring.datasource.password=${TH5_DB_PASSWORD}", "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=false", "spring.liquibase.enabled=false", "spring.sql.init.mode=never"
})
@Transactional
class Th5ApiTest {
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired BookingRepository bookings;
    @Autowired ProviderProfileRepository providers;
    @Autowired RepairQuoteRepository quotes;
    @Autowired EntityManager em;
    @Autowired JwtService jwt;
    @Autowired PasswordEncoder passwords;
    private final ObjectMapper json = new ObjectMapper();
    private MockMvc mvc;
    private User customer;
    private static final String PASSWORD = "Demo-th5-123";

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        customer = account("CUSTOMER");
    }

    private User account(String role) {
        String id = UUID.randomUUID().toString();
        User u = new User();
        u.setFullName("Guest TH5");
        u.setEmail("th5-" + id + "@example.test");
        u.setPhone("09" + String.format("%08d", Math.floorMod(id.hashCode(), 100000000)));
        u.setPasswordHash(passwords.encode(PASSWORD));
        u.setStatus("active");
        u.setCurrentRole(role);
        return users.saveAndFlush(u);
    }

    private ResultActions login(String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", customer.getEmail(), "password", password))));
    }

    private ResultActions send(String path, String body, User actor) throws Exception {
        return mvc.perform(post(path).header("Authorization", "Bearer " + jwt.generateToken(actor))
                .contentType("application/json").content(body));
    }

    private UUID responseId(ResultActions result) throws Exception {
        return UUID.fromString(json.readTree(result.andReturn().getResponse().getContentAsByteArray())
                .get("id").asText());
    }

    @Test void tc10_login() throws Exception {
        var result = login(PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(customer.getEmail()))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
        String token = json.readTree(result.andReturn().getResponse().getContentAsByteArray())
                .get("accessToken").asText();
        assertTrue(jwt.isTokenValid(token, customer));
        assertEquals(customer.getId().toString(), jwt.extractUserId(token));
    }

    @Test void tc11_wrongPassword() throws Exception {
        login("wrong-password").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    private Booking inspectingJob(User mechanic) {
        ProviderProfile profile = new ProviderProfile();
        profile.setUser(mechanic);
        profile.setApprovalStatus(ApprovalStatus.APPROVED);
        profile.setBusinessName("Garage TH5");
        profile.setIdDocumentUrl("https://example.test/test.jpg");
        profile.setActive(true);
        providers.saveAndFlush(profile);
        Booking job = new Booking();
        job.setCustomer(customer); job.setProvider(profile);
        job.setStatus(BookingStatus.INSPECTING); job.setLatitude(10.77); job.setLongitude(106.69);
        job.setAddress("12 Le Loi"); job.setVehicleBrand("Honda"); job.setVehicleModel("Wave");
        job.setProblemDescription("Thung lop");
        return bookings.saveAndFlush(job);
    }

    private RepairQuote pending(Booking job) {
        RepairQuote quote = new RepairQuote();
        quote.setBooking(job);
        quote.setDiagnosisNote("Kiem tra xe");
        quote.setStatus(QuoteStatus.PENDING);
        return quotes.saveAndFlush(quote);
    }

    private ResultActions accept(RepairQuote quote) throws Exception {
        return send("/api/bookings/" + quote.getBooking().getId() + "/quotes/" + quote.getId()
                + "/accept", "", customer);
    }

    @Test void tc12_acceptOnce() throws Exception {
        Booking job = inspectingJob(account("PROVIDER"));
        RepairQuote quote = pending(job);
        accept(quote).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        em.flush(); em.clear();
        assertEquals(QuoteStatus.ACCEPTED, quotes.findById(quote.getId()).orElseThrow().getStatus());
        assertEquals(BookingStatus.IN_PROGRESS, bookings.findById(job.getId()).orElseThrow().getStatus());
    }

    @Test void tc13_acceptTwice() throws Exception {
        Booking job = inspectingJob(account("PROVIDER"));
        RepairQuote quote = pending(job);
        accept(quote).andExpect(status().isOk());
        accept(quote).andExpect(status().isConflict());
        em.flush(); em.clear();
        assertEquals(QuoteStatus.ACCEPTED, quotes.findById(quote.getId()).orElseThrow().getStatus());
    }

    @Test void tc14_quote() throws Exception {
        User mechanic = account("PROVIDER");
        Booking job = inspectingJob(mechanic);
        String body = """
                {"diagnosis_note":"Thay ruot","items":[
                 {"item_type":"PART","name":"Ruot","quantity":2,"unit_price":35000},
                 {"item_type":"LABOR","name":"Cong thay","quantity":1,"unit_price":20000}]}
                """;
        UUID id = responseId(send("/api/bookings/" + job.getId() + "/quotes", body, mechanic)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.totalAmount").value(org.hamcrest.Matchers.is(90000.0), Double.class)));
        em.flush(); em.clear();
        RepairQuote q = quotes.findById(id).orElseThrow();
        assertEquals(job.getId(), q.getBooking().getId());
        assertEquals(QuoteStatus.PENDING, q.getStatus());
        assertEquals(0, new BigDecimal("90000").compareTo(q.getTotalAmount()));
        assertEquals(java.util.List.of(20000, 70000), q.getItems().stream()
                .map(i -> i.getAmount().intValueExact()).sorted().toList());
    }
}
