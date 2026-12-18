package com.nhom6.motofix;

import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.service.GoogleIdTokenVerifier;
import com.nhom6.motofix.service.GoogleIdTokenVerifier.VerifiedGoogleClaims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "push.expo.enabled=false")
class Phase08GoogleAuthTests {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @MockitoBean private GoogleIdTokenVerifier googleIdTokenVerifier;

    private MockMvc mvc;
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void tearDown() {
        for (UUID id : createdUserIds) {
            userRepository.findById(id).ifPresent(userRepository::delete);
        }
        createdUserIds.clear();
    }

    @Test
    @DisplayName("Web /api/auth/google enforces X-MotoFix-CSRF: 1")
    void webGoogleAuthEnforcesCsrf() throws Exception {
        mvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"fake\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("First-time Google user: REGISTRATION_REQUIRED -> requires phone -> creates CUSTOMER without password -> subsequent login AUTHENTICATED")
    void newGoogleUserRegistrationAndRelogin() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "guser-" + suffix + "@example.test";
        String sub = "google-sub-" + suffix;
        String phone = "09" + Math.abs(suffix.hashCode() % 100_000_000);
        if (phone.length() < 10) {
            phone = "0912345678".substring(0, 10 - suffix.substring(0, 4).length()) + "9999";
        }
        String uniquePhone = "09" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100_000_000);

        when(googleIdTokenVerifier.verify("tok-new-" + suffix))
                .thenReturn(new VerifiedGoogleClaims(sub, email, true, "Google Test User", "https://example.test/av.png"));

        // 1. Initial call returns REGISTRATION_REQUIRED without creating DB user
        mvc.perform(post("/api/mobile/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"tok-new-" + suffix + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTRATION_REQUIRED"))
                .andExpect(jsonPath("$.googleProfile.email").value(email))
                .andExpect(jsonPath("$.googleProfile.fullName").value("Google Test User"));

        assertTrue(userRepository.findByEmail(email).isEmpty());

        // 2. Completing without phone fails validation (400)
        mvc.perform(post("/api/mobile/auth/google/complete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"tok-new-" + suffix + "\",\"fullName\":\"Google Test User\",\"phone\":\"\"}"))
                .andExpect(status().isBadRequest());

        // 3. Completing with valid phone succeeds and returns mobile tokens
        mvc.perform(post("/api/mobile/auth/google/complete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"tok-new-" + suffix + "\",\"fullName\":\"Google Test User\",\"phone\":\"" + uniquePhone + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.currentRole").value("CUSTOMER"))
                .andExpect(jsonPath("$.user.roles[0]").value("CUSTOMER"));

        User saved = userRepository.findByEmail(email).orElseThrow();
        createdUserIds.add(saved.getId());
        assertNull(saved.getPasswordHash());
        assertEquals(sub, saved.getGoogleSub());
        assertEquals("GOOGLE", saved.getAuthProvider());
        assertEquals(uniquePhone, saved.getPhone());

        // 4. Subsequent login with Google succeeds directly as AUTHENTICATED
        mvc.perform(post("/api/mobile/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"tok-new-" + suffix + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTHENTICATED"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty());

        // 5. Web /api/auth/google sets HttpOnly cookie and does NOT expose refreshToken in JSON body
        mvc.perform(post("/api/auth/google")
                        .header("X-MotoFix-CSRF", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"tok-new-" + suffix + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Set-Cookie", containsString("motofix_refresh=")))
                .andExpect(jsonPath("$.status").value("AUTHENTICATED"))
                .andExpect(content().string(not(containsString("refreshToken"))));

        // 6. Google-only user attempting password login receives 401
        mvc.perform(post("/api/mobile/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"12345678\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Existing email user requires password verification before linking Google account")
    void existingEmailRequiresPasswordToLinkGoogle() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "local-" + suffix + "@example.test";
        String uniquePhone = "09" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100_000_000);
        String sub = "google-link-sub-" + suffix;

        Role customerRole = roleRepository.findByName("CUSTOMER").orElseThrow();
        User existing = new User();
        existing.setFullName("Existing Local");
        existing.setEmail(email);
        existing.setPhone(uniquePhone);
        existing.setPasswordHash(passwordEncoder.encode("Secret123@"));
        existing.setCurrentRole("CUSTOMER");
        existing.setAuthProvider("LOCAL");
        existing.getRoles().add(customerRole);
        existing = userRepository.save(existing);
        createdUserIds.add(existing.getId());

        when(googleIdTokenVerifier.verify("tok-link-" + suffix))
                .thenReturn(new VerifiedGoogleClaims(sub, email, true, "Google Name", null));

        // 1. Returns LINK_REQUIRED without linking yet
        mvc.perform(post("/api/mobile/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"tok-link-" + suffix + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LINK_REQUIRED"));

        assertNull(userRepository.findById(existing.getId()).orElseThrow().getGoogleSub());

        // 2. Wrong password returns 401
        mvc.perform(post("/api/mobile/auth/google/link")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"tok-link-" + suffix + "\",\"password\":\"WrongPass123\"}"))
                .andExpect(status().isUnauthorized());

        // 3. Correct password links googleSub and upgrades authProvider to LOCAL_GOOGLE
        mvc.perform(post("/api/mobile/auth/google/link")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"tok-link-" + suffix + "\",\"password\":\"Secret123@\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty());

        User linked = userRepository.findById(existing.getId()).orElseThrow();
        assertEquals(sub, linked.getGoogleSub());
        assertEquals("LOCAL_GOOGLE", linked.getAuthProvider());
    }
}
