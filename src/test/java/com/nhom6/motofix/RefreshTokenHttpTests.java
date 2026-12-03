package com.nhom6.motofix;

import com.nhom6.motofix.controller.AuthController;
import com.nhom6.motofix.controller.UserController;
import com.nhom6.motofix.config.SecurityConfig;
import com.nhom6.motofix.dto.respond.LoginResponse;
import com.nhom6.motofix.dto.respond.MessageResponse;
import com.nhom6.motofix.dto.respond.SwitchRoleResponse;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.security.JwtAuthenticationFilter;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthService;
import com.nhom6.motofix.service.AuthSessionService.IssuedToken;
import com.nhom6.motofix.service.UserService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {AuthController.class, UserController.class, RefreshTokenHttpTests.ProtectedEndpoint.class},
        properties = "auth.cors.allowed-origins=http://localhost:5173")
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, RefreshTokenHttpTests.ProtectedEndpoint.class})
class RefreshTokenHttpTests {
    private static final String CSRF = "X-MotoFix-CSRF";
    private static final String COOKIE = "motofix_refresh";
    private static final String ORIGIN = "http://localhost:5173";
    private static final String RAW = "a".repeat(43);
    private static final String LOGIN = """
            {"email":"user@example.test","password":"Password123@"}
            """;

    @Autowired MockMvc mvc;
    @MockitoBean AuthService auth;
    @MockitoBean JwtService jwt;
    @MockitoBean UserService users;

    @Test
    void loginPreservesJsonContractAndSetsPersistentHttpOnlyCookie() throws Exception {
        when(auth.login(any())).thenReturn(tokens());
        mvc.perform(post("/api/auth/login").header(CSRF, "1").header(HttpHeaders.ORIGIN, ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON).content(LOGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString(COOKIE + "=" + RAW)))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Secure")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Lax")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Path=/api/auth")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=")))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                .andExpect(jsonPath("$.accessToken").value("access"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.currentRole").value("CUSTOMER"))
                .andExpect(content().string(not(containsString(RAW))));
    }

    @Test
    void expiredBearerDoesNotStopCookieRefresh() throws Exception {
        when(jwt.parseAccess("expired")).thenThrow(new BadCredentialsException("Expired"));
        when(auth.refresh(RAW)).thenReturn(new AuthService.RefreshResult(AuthService.RefreshStatus.ROTATED, tokens()));
        mvc.perform(post("/api/auth/refresh").header(CSRF, "1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired").cookie(new Cookie(COOKIE, RAW)))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.accessToken").value("access"));
    }

    @Test
    void invalidAndConcurrentRefreshResponsesNeverOverwriteCookies() throws Exception {
        when(auth.refresh(RAW)).thenReturn(
                new AuthService.RefreshResult(AuthService.RefreshStatus.CONCURRENT, null),
                new AuthService.RefreshResult(AuthService.RefreshStatus.INVALID, null));
        mvc.perform(post("/api/auth/refresh").header(CSRF, "1").cookie(new Cookie(COOKIE, RAW)))
                .andExpect(status().isConflict()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mvc.perform(post("/api/auth/refresh").header(CSRF, "1").cookie(new Cookie(COOKIE, RAW)))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    @Test
    void logoutClearsCookieOnlyAfterSuccess() throws Exception {
        when(auth.logout(isNull(), any())).thenThrow(new ConflictException("Active booking"))
                .thenReturn(new MessageResponse("Logged out successfully"));
        mvc.perform(post("/api/auth/logout").header(CSRF, "1").cookie(new Cookie(COOKIE, RAW)))
                .andExpect(status().isConflict()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mvc.perform(post("/api/auth/logout").header(CSRF, "1").cookie(new Cookie(COOKIE, RAW)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Path=/api/auth")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Lax")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Secure")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"login", "refresh", "logout"})
    void cookieEndpointsRequireCsrfHeader(String endpoint) throws Exception {
        mvc.perform(post("/api/auth/" + endpoint).contentType(MediaType.APPLICATION_JSON).content(LOGIN))
                .andExpect(status().isForbidden());
        verifyNoInteractions(auth);
    }

    @Test
    void corsAllowsCredentialedPreflightOnlyForConfiguredOrigin() throws Exception {
        mvc.perform(options("/api/auth/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, CSRF))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
        mvc.perform(post("/api/auth/refresh").header(HttpHeaders.ORIGIN, "https://unlisted.example")
                        .header(CSRF, "1").cookie(new Cookie(COOKIE, RAW)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(auth);
    }

    @Test
    void roleSwitchUsesTheAuthenticatedSessionAndDoesNotTouchTheRefreshCookie() throws Exception {
        JwtService.Access access = stubCustomerAccess();
        when(users.switchRole(eq(access), any()))
                .thenReturn(new SwitchRoleResponse("PROVIDER", "new-access", "Switched"));
        mvc.perform(patch("/api/users/me/current-role").header(HttpHeaders.AUTHORIZATION, "Bearer customer")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"targetRole":"PROVIDER"}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").value("new-access"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    @Test
    void malformedAuthenticationBodyIsRejectedWithoutEchoingCredentials() throws Exception {
        mvc.perform(post("/api/auth/login").header(CSRF, "1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":unquotedPassword123}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("unquotedPassword123"))));
        verifyNoInteractions(auth);
    }

    @Test
    void protectedEndpointDistinguishesInvalidCredentialsAndInsufficientAuthority() throws Exception {
        when(jwt.parseAccess(RAW)).thenThrow(new BadCredentialsException("Invalid"));
        mvc.perform(get("/provider-only").cookie(new Cookie(COOKIE, RAW)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/provider-only").header(HttpHeaders.AUTHORIZATION, "Bearer " + RAW))
                .andExpect(status().isUnauthorized());

        stubCustomerAccess();
        mvc.perform(get("/provider-only").header(HttpHeaders.AUTHORIZATION, "Bearer customer"))
                .andExpect(status().isForbidden());
    }

    private JwtService.Access stubCustomerAccess() {
        var access = new JwtService.Access(UUID.randomUUID(), UUID.randomUUID(), 0,
                "CUSTOMER", Instant.now().plusSeconds(60));
        var authentication = new UsernamePasswordAuthenticationToken("customer", null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        authentication.setDetails(access);
        when(jwt.parseAccess("customer")).thenReturn(access);
        when(jwt.authenticate(access)).thenReturn(authentication);
        return access;
    }

    private AuthService.Tokens tokens() {
        var user = new LoginResponse.UserInfo(UUID.randomUUID(), "User", "user@example.test",
                Set.of("CUSTOMER"), "CUSTOMER", null);
        return new AuthService.Tokens(new LoginResponse<>("access", "Bearer", user),
                new IssuedToken(UUID.randomUUID(), RAW, Instant.now().plusSeconds(600)));
    }

    @RestController
    public static class ProtectedEndpoint {
        @GetMapping("/provider-only")
        @PreAuthorize("hasRole('PROVIDER')")
        public String protectedResource() {
            return "ok";
        }
    }
}
