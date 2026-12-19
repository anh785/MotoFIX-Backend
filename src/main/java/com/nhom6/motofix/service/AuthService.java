package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.request.ForgotPasswordRequest;
import com.nhom6.motofix.dto.request.GoogleCompleteRegistrationRequest;
import com.nhom6.motofix.dto.request.GoogleLinkAccountRequest;
import com.nhom6.motofix.dto.request.LoginRequest;
import com.nhom6.motofix.dto.request.RegisterRequest;
import com.nhom6.motofix.dto.request.ResetPasswordRequest;
import com.nhom6.motofix.dto.request.ResetPasswordWithTokenRequest;
import com.nhom6.motofix.dto.respond.GoogleProfilePreview;
import com.nhom6.motofix.dto.respond.LoginResponse;
import com.nhom6.motofix.dto.respond.MessageResponse;
import com.nhom6.motofix.dto.respond.RegisterResponse;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.Gender;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.repository.UserPushTokenRepository;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.ResourceNotFoundException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.mapper.UserMapper;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.repository.AuthSessionRepository.RefreshToken;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthSessionService.IssuedToken;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {
    private static final long REFRESH_OVERLAP_SECONDS = 2;
    private final UserMapper userMapper;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final UserService userService;
    private final ProviderProfileRepository providerProfileRepository;
    private final BookingOfferRepository bookingOfferRepository;
    private final PasswordRecoveryService passwordRecovery;
    private final WebSocketSyncService webSocketSyncService;
    private final AuthSessionService sessions;
    private final GoogleIdTokenVerifier googleIdTokenVerifier;
    private final UserPushTokenRepository userPushTokenRepository;

    public record Tokens(LoginResponse<LoginResponse.UserInfo> response, IssuedToken refresh) {
    }

    public enum RefreshStatus {
        ROTATED, INVALID, CONCURRENT
    }

    public record RefreshResult(RefreshStatus status, Tokens tokens) {
    }

    public enum GoogleAuthStatus {
        AUTHENTICATED, REGISTRATION_REQUIRED, LINK_REQUIRED
    }

    public record GoogleAuthOutcome(
            GoogleAuthStatus status,
            Tokens tokens,
            GoogleProfilePreview googleProfile,
            String message) {
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request) {

        // 1. Normalize dữ liệu
        String email = request.email().trim().toLowerCase();
        String phone = request.phone().trim();

        // 2. Kiểm tra email
        if (userRepository.existsByEmail(email)) {
            throw new BadRequestException("Email already exists");
        }

        // 3. Kiểm tra phone
        if (userRepository.existsByPhone(phone)) {
            throw new BadRequestException("Phone already exists");
        }

        // 4. Tìm role CUSTOMER hoặc USER
        Role customerRole = roleRepository.findByName("CUSTOMER")
                .or(() -> roleRepository.findByName("USER"))
                .orElseGet(() -> {
                    Role r = new Role();
                    r.setName("CUSTOMER");
                    return roleRepository.save(r);
                });

        // 5. Tạo user
        User user = userMapper.toEntity(request);
        user.setEmail(email);
        user.setPhone(phone);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setCurrentRole("CUSTOMER");
        user.setTokenVersion(0);
        user.getRoles().add(customerRole);

        // 6. Lưu user
        User savedUser = userRepository.save(user);

        return userMapper.toResponse(savedUser);
    }

    /**
     * Xử lý đăng nhập, khôi phục vai đã lưu và khởi tạo JWT Token
     */
    @Transactional
    public Tokens login(LoginRequest request) {

        // 1. Chuẩn hóa email tìm kiếm
        String email = request.email().trim().toLowerCase();

        // 2. Tìm kiếm User theo email
        User user = userRepository.findByEmailWithLock(email)
                .orElseThrow(() -> new UnauthorizedException("Invalid email or password"));

        // 3. Kiểm tra trạng thái tài khoản
        if (!AuthSessionService.accountActive(user)) {
            throw new UnauthorizedException("Account is locked");
        }

        // 4. Kiểm tra tính hợp lệ của mật khẩu
        if (user.getPasswordHash() == null || user.getPasswordHash().isBlank()) {
            throw new UnauthorizedException(
                    "Tài khoản này đăng nhập bằng Google và chưa có mật khẩu. Vui lòng tiếp tục với Google hoặc dùng Quên mật khẩu.");
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid email or password");
        }

        // 5. Khôi phục vai đã lưu
        if (user.getCurrentRole() == null || user.getCurrentRole().isBlank()) {
            user.setCurrentRole("CUSTOMER");
            user = userRepository.save(user);
        }

        return tokensFor(user, sessions.start(user));
    }

    @Transactional
    public RefreshResult refresh(String value) {
        RefreshToken observed = sessions.find(value).orElse(null);
        if (observed == null) {
            return new RefreshResult(RefreshStatus.INVALID, null);
        }
        User user = userRepository.findByIdWithLock(observed.userId()).orElse(null);
        RefreshToken token = sessions.find(value).orElse(null);
        if (token == null || !isLive(token, user, token.observedAt())) {
            return new RefreshResult(RefreshStatus.INVALID, null);
        }
        if (token.revokedAt() != null) {
            if (token.replacedBy() != null
                    && (observed.revokedAt() == null
                            || observed.observedAt()
                                    .isBefore(token.revokedAt().plusSeconds(REFRESH_OVERLAP_SECONDS)))) {
                // Only the winner gets credentials and can set a cookie.
                return new RefreshResult(RefreshStatus.CONCURRENT, null);
            }
            if (token.replacedBy() != null) {
                sessions.revoke(token.sessionId(), token.observedAt());
            }
            // Return normally so that replay revocation is committed before the controller
            // sends 401.
            return new RefreshResult(RefreshStatus.INVALID, null);
        }
        return new RefreshResult(RefreshStatus.ROTATED, tokensFor(user, sessions.rotate(token, token.observedAt())));
    }

    private Tokens tokensFor(User user, IssuedToken refresh) {
        return new Tokens(new LoginResponse<>(jwtService.generateToken(user, refresh.sessionId()), "Bearer",
                userMapper.toLoginUserInfo(user)), refresh);
    }

    private boolean isLive(RefreshToken token, User user, Instant now) {
        return token != null && user != null && AuthSessionService.accountActive(user)
                && token.tokenVersion() == AuthSessionService.version(user)
                && token.sessionRevokedAt() == null && token.sessionExpiresAt().isAfter(now)
                && token.expiresAt().isAfter(now);
    }

    /**
     * API: Đăng xuất người dùng.
     * Quy tắc:
     * - Kiểm tra đơn mở ở cả 2 vai: nếu có đơn chưa hoàn tất, ném ConflictException
     * (trả ID và status) và không đăng xuất.
     * - Nếu hợp lệ: nếu tài khoản có hồ sơ thợ, tự động offline và expire các offer
     * PENDING/ACCEPTED trên booking SEARCHING.
     * - Thu hồi phiên hiện tại, giữ các phiên đăng nhập khác còn hiệu lực.
     */
    @Transactional
    public MessageResponse logout(JwtService.Access access, String refreshValue) {
        return logout(access, refreshValue, null);
    }

    @Transactional
    public MessageResponse logout(JwtService.Access access, String refreshValue, String expoPushToken) {
        RefreshToken observed = sessions.find(refreshValue).orElse(null);
        if (access == null && observed == null) {
            throw new UnauthorizedException("Invalid login session");
        }
        UUID userId = access != null ? access.userId() : observed.userId();
        User user = userRepository.findByIdWithLock(userId)
                .orElseThrow(() -> new UnauthorizedException("Invalid login session"));
        RefreshToken refresh = observed == null ? null : sessions.find(refreshValue).orElse(null);
        boolean validAccess = access != null && jwtService.isValid(access, user);
        Instant now = Instant.now();
        boolean validRefresh = isLive(refresh, user, now) && refresh.revokedAt() == null;
        if ((!validAccess && !validRefresh)
                || (access != null && refresh != null && !access.sessionId().equals(refresh.sessionId()))) {
            throw new UnauthorizedException("Invalid login session");
        }
        UUID sessionId = validAccess ? access.sessionId() : refresh.sessionId();

        // Serialize the availability change and booking check with offer selection.
        ProviderProfile profile = providerProfileRepository.findByUserIdWithLock(user.getId()).orElse(null);
        userService.checkNoActiveBookings(user, "Không thể đăng xuất khi đang có đơn cứu hộ chưa hoàn tất");
        sessions.revoke(sessionId, now);

        // 2. Chỉ vô hiệu hóa push token sau khi checkNoActiveBookings thành công
        if (expoPushToken != null && !expoPushToken.isBlank()) {
            userPushTokenRepository.deactivateByExpoPushTokenAndUserId(expoPushToken.trim(), user.getId(), now);
        }
        boolean hasOtherActiveSession = sessions.hasActiveSession(user);
        if (!hasOtherActiveSession) {
            userPushTokenRepository.deactivateAllByUserId(user.getId(), now);
        }
        if (profile != null && profile.isActive()) {
            List<BookingOffer> waitingOffers = bookingOfferRepository.findWaitingOffersForProvider(
                    profile.getId(),
                    List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED),
                    BookingStatus.SEARCHING);
            profile.setActive(false);
            providerProfileRepository.saveAndFlush(profile);

            bookingOfferRepository.expireOffersForProvider(
                    profile.getId(),
                    OfferStatus.EXPIRED,
                    List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED),
                    BookingStatus.SEARCHING);
            for (BookingOffer o : waitingOffers) {
                webSocketSyncService.notifyOfferExpired(profile.getId(), o.getId(), o.getBooking().getId());
                webSocketSyncService.notifyOfferExpiredForBooking(o.getBooking().getId(), o.getId(), profile.getId());
            }
            webSocketSyncService.notifyProviderAvailabilityChanged(profile.getId());
            log.info("Provider {} logged out: set offline and expired waiting offers", profile.getId());
        }

        return new MessageResponse("Logged out successfully");
    }

    public MessageResponse forgotPassword(ForgotPasswordRequest request) {
        return passwordRecovery.requestCode(request);
    }

    public MessageResponse resetPasswordWithToken(ResetPasswordWithTokenRequest request) {
        return passwordRecovery.resetPassword(request);
    }

    /**
     * API 2: Đổi mật khẩu trong phiên (đã đăng nhập)
     */
    @Transactional
    public MessageResponse resetPassword(User currentUser, ResetPasswordRequest request) {
        if (currentUser == null) {
            throw new UnauthorizedException("User is not authenticated");
        }

        User user = userRepository.findByIdWithLock(currentUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if ("locked".equalsIgnoreCase(user.getStatus())) {
            throw new UnauthorizedException("Account is locked");
        }

        // 1. Xác thực mật khẩu hiện tại
        if (user.getPasswordHash() == null || user.getPasswordHash().isBlank()) {
            throw new BadRequestException(
                    "Tài khoản đăng nhập bằng Google chưa thiết lập mật khẩu. Vui lòng dùng Quên mật khẩu để tạo mật khẩu.");
        }
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new BadRequestException("Current password is incorrect");
        }

        // 2. Kiểm tra mật khẩu mới và xác nhận mật khẩu mới có trùng khớp không
        if (!request.newPassword().equals(request.confirmPassword())) {
            throw new BadRequestException("New password and confirmation password do not match");
        }

        // 3. Không cho phép đặt mật khẩu mới trùng mật khẩu hiện tại
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BadRequestException("New password must not be the same as the current password");
        }

        // 4. Mã hóa mật khẩu mới và lưu vào CSDL
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setPasswordResetToken(null);
        user.setPasswordResetTokenExpiry(null);
        sessions.invalidateAll(user);
        userRepository.save(user);

        return new MessageResponse("Password reset successfully");
    }

    @Transactional
    public GoogleAuthOutcome authenticateWithGoogle(String idToken) {
        GoogleIdTokenVerifier.VerifiedGoogleClaims claims = googleIdTokenVerifier.verify(idToken);
        String email = claims.email().trim().toLowerCase();

        User bySub = userRepository.findByGoogleSubWithLock(claims.sub()).orElse(null);
        if (bySub != null) {
            if (!AuthSessionService.accountActive(bySub)) {
                throw new UnauthorizedException("Account is locked");
            }
            if (bySub.getCurrentRole() == null || bySub.getCurrentRole().isBlank()) {
                bySub.setCurrentRole("CUSTOMER");
                bySub = userRepository.save(bySub);
            }
            return new GoogleAuthOutcome(
                    GoogleAuthStatus.AUTHENTICATED,
                    tokensFor(bySub, sessions.start(bySub)),
                    null,
                    null);
        }

        User byEmail = userRepository.findByEmailWithLock(email).orElse(null);
        if (byEmail != null) {
            if (!AuthSessionService.accountActive(byEmail)) {
                throw new UnauthorizedException("Account is locked");
            }
            if (byEmail.getGoogleSub() != null && !byEmail.getGoogleSub().equals(claims.sub())) {
                throw new BadRequestException("Email này đã được liên kết với một tài khoản Google khác");
            }
            return new GoogleAuthOutcome(
                    GoogleAuthStatus.LINK_REQUIRED,
                    null,
                    new GoogleProfilePreview(email, claims.fullName(), claims.avatarUrl()),
                    "Email đã tồn tại trong hệ thống. Vui lòng nhập mật khẩu hiện tại để liên kết tài khoản Google.");
        }

        return new GoogleAuthOutcome(
                GoogleAuthStatus.REGISTRATION_REQUIRED,
                null,
                new GoogleProfilePreview(email, claims.fullName(), claims.avatarUrl()),
                null);
    }

    @Transactional
    public Tokens completeGoogleRegistration(GoogleCompleteRegistrationRequest request) {
        GoogleIdTokenVerifier.VerifiedGoogleClaims claims = googleIdTokenVerifier.verify(request.idToken());
        String email = claims.email().trim().toLowerCase();
        String fullName = request.fullName().trim();
        String phone = request.phone().trim();

        if (fullName.isEmpty()) {
            throw new BadRequestException("Full name cannot be empty");
        }
        if (phone.isEmpty()) {
            throw new BadRequestException("Phone number is required");
        }

        if (userRepository.findByGoogleSubWithLock(claims.sub()).isPresent()) {
            throw new BadRequestException("Tài khoản Google này đã được đăng ký");
        }
        if (userRepository.existsByEmail(email)) {
            throw new BadRequestException(
                    "Email đã tồn tại trong hệ thống. Vui lòng xác thực mật khẩu để liên kết tài khoản Google.");
        }
        if (userRepository.existsByPhone(phone)) {
            throw new BadRequestException("Phone already exists");
        }

        Role customerRole = roleRepository.findByName("CUSTOMER")
                .or(() -> roleRepository.findByName("USER"))
                .orElseGet(() -> {
                    Role r = new Role();
                    r.setName("CUSTOMER");
                    return roleRepository.save(r);
                });

        User user = new User();
        user.setFullName(fullName);
        user.setEmail(email);
        user.setPhone(phone);
        user.setPasswordHash(null);
        user.setGoogleSub(claims.sub());
        user.setAuthProvider("GOOGLE");
        String avatarUrl = request.avatarUrl() != null && !request.avatarUrl().isBlank()
                ? request.avatarUrl().trim()
                : claims.avatarUrl();
        user.setAvatarUrl(avatarUrl);
        if (request.gender() != null && !request.gender().isBlank()) {
            user.setGender(Gender.fromString(request.gender()));
        }
        user.setCurrentRole("CUSTOMER");
        user.setTokenVersion(0);
        user.getRoles().add(customerRole);

        User savedUser = userRepository.saveAndFlush(user);
        return tokensFor(savedUser, sessions.start(savedUser));
    }

    @Transactional
    public Tokens linkGoogleAccount(GoogleLinkAccountRequest request) {
        GoogleIdTokenVerifier.VerifiedGoogleClaims claims = googleIdTokenVerifier.verify(request.idToken());
        String email = claims.email().trim().toLowerCase();

        User user = userRepository.findByEmailWithLock(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if (!AuthSessionService.accountActive(user)) {
            throw new UnauthorizedException("Account is locked");
        }

        if (user.getPasswordHash() == null || user.getPasswordHash().isBlank()
                || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Mật khẩu không chính xác");
        }

        User existingSubOwner = userRepository.findByGoogleSubWithLock(claims.sub()).orElse(null);
        if (existingSubOwner != null && !existingSubOwner.getId().equals(user.getId())) {
            throw new BadRequestException("Tài khoản Google này đã được liên kết với người dùng khác");
        }
        if (user.getGoogleSub() != null && !user.getGoogleSub().equals(claims.sub())) {
            throw new BadRequestException("Tài khoản này đã được liên kết với một tài khoản Google khác");
        }

        user.setGoogleSub(claims.sub());
        user.setAuthProvider("LOCAL_GOOGLE");
        if ((user.getAvatarUrl() == null || user.getAvatarUrl().isBlank()) && claims.avatarUrl() != null) {
            user.setAvatarUrl(claims.avatarUrl());
        }
        if (user.getCurrentRole() == null || user.getCurrentRole().isBlank()) {
            user.setCurrentRole("CUSTOMER");
        }

        User savedUser = userRepository.saveAndFlush(user);
        return tokensFor(savedUser, sessions.start(savedUser));
    }
}
