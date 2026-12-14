package com.nhom6.motofix;

import com.nhom6.motofix.config.SecurityConfig;
import com.nhom6.motofix.controller.AuthController;
import com.nhom6.motofix.controller.MobileAuthController;
import com.nhom6.motofix.dto.respond.LoginResponse;
import com.nhom6.motofix.dto.respond.MessageResponse;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.security.JwtAuthenticationFilter;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthService;
import com.nhom6.motofix.service.AuthSessionService.IssuedToken;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {MobileAuthController.class, AuthController.class},
        properties = "auth.cors.allowed-origins=http://localhost:5173"
)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class MobileAuthHttpTests {
    private static final String RAW_REFRESH = "m".repeat(43);
    private static final String NEXT_REFRESH = "n".repeat(43);
    private static final String LOGIN_BODY = """
            {"email":"mobile@example.test","password":"Password123@"}
            """;

    @Autowired MockMvc mvc;
    @MockitoBean AuthService auth;
    @MockitoBean JwtService jwt;

    @Test
    void mobileLoginReturnsTokensInBodyWithoutSettingCookie() throws Exception {
        when(auth.login(any())).thenReturn(tokens(RAW_REFRESH));

        mvc.perform(post("/api/mobile/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN_BODY))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.accessToken").value("access-token"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.refreshToken").value(RAW_REFRESH))
                .andExpect(jsonPath("$.refreshExpiresAt").isNotEmpty())
                .andExpect(jsonPath("$.user.currentRole").value("CUSTOMER"));
    }

    @Test
    void webLoginRemainsCookieOnlyAndNeverExposesRefreshTokenInBody() throws Exception {
        when(auth.login(any())).thenReturn(tokens(RAW_REFRESH));

        mvc.perform(post("/api/auth/login")
                        .header("X-MotoFix-CSRF", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN_BODY))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("motofix_refresh=" + RAW_REFRESH)))
                .andExpect(content().string(not(containsString(RAW_REFRESH))));
    }

    @Test
    void mobileRefreshRotatesTokenEvenWhenExpiredBearerIsSent() throws Exception {
        when(jwt.parseAccess("expired")).thenThrow(new BadCredentialsException("Expired"));
        when(auth.refresh(RAW_REFRESH))
                .thenReturn(new AuthService.RefreshResult(AuthService.RefreshStatus.ROTATED, tokens(NEXT_REFRESH)));

        mvc.perform(post("/api/mobile/auth/refresh")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + RAW_REFRESH + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.accessToken").value("access-token"))
                .andExpect(jsonPath("$.refreshToken").value(NEXT_REFRESH));
    }

    @Test
    void mobileRefreshReturns409OnConcurrentAnd401OnInvalid() throws Exception {
        when(auth.refresh(RAW_REFRESH)).thenReturn(
                new AuthService.RefreshResult(AuthService.RefreshStatus.CONCURRENT, null),
                new AuthService.RefreshResult(AuthService.RefreshStatus.INVALID, null)
        );

        mvc.perform(post("/api/mobile/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + RAW_REFRESH + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        mvc.perform(post("/api/mobile/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + RAW_REFRESH + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    @Test
    void mobileRefreshRejectsBlankRefreshToken() throws Exception {
        mvc.perform(post("/api/mobile/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"   \"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(auth);
    }

    @Test
    void mobileLogoutDelegatesAccessAndRefreshAndPropagates409ActiveBooking() throws Exception {
        var access = new JwtService.Access(UUID.randomUUID(), UUID.randomUUID(), 0,
                "CUSTOMER", Instant.now().plusSeconds(300));
        var authentication = new UsernamePasswordAuthenticationToken("customer", null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        authentication.setDetails(access);
        when(jwt.parseAccess("valid-access")).thenReturn(access);
        when(jwt.authenticate(access)).thenReturn(authentication);

        when(auth.logout(eq(access), eq(RAW_REFRESH)))
                .thenThrow(new ConflictException("Không thể đăng xuất khi đang có đơn cứu hộ chưa hoàn tất"))
                .thenReturn(new MessageResponse("Logged out successfully"));

        mvc.perform(post("/api/mobile/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + RAW_REFRESH + "\"}"))
                .andExpect(status().isConflict());

        mvc.perform(post("/api/mobile/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + RAW_REFRESH + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.message").value("Logged out successfully"));
    }

    @Test
    void mobileLogoutWorksWithRefreshTokenOnlyWhenAccessExpired() throws Exception {
        when(jwt.parseAccess("expired")).thenThrow(new BadCredentialsException("Expired"));
        when(auth.logout(isNull(), eq(RAW_REFRESH)))
                .thenReturn(new MessageResponse("Logged out successfully"));

        mvc.perform(post("/api/mobile/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + RAW_REFRESH + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Logged out successfully"));

        verify(auth).logout(isNull(), eq(RAW_REFRESH));
    }

    @Test
    void mobileLogoutWithoutCredentialsReturns401() throws Exception {
        when(auth.logout(isNull(), isNull())).thenThrow(new UnauthorizedException("Invalid login session"));

        mvc.perform(post("/api/mobile/auth/logout"))
                .andExpect(status().isUnauthorized());
    }

    private AuthService.Tokens tokens(String refreshValue) {
        var user = new LoginResponse.UserInfo(
                UUID.randomUUID(), "Mobile User", "mobile@example.test",
                Set.of("CUSTOMER"), "CUSTOMER", null);
        return new AuthService.Tokens(
                new LoginResponse<>("access-token", "Bearer", user),
                new IssuedToken(UUID.randomUUID(), refreshValue, Instant.now().plusSeconds(600))
        );
    }
}
