package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.request.ForgotPasswordRequest;
import com.nhom6.motofix.dto.request.ResetPasswordWithTokenRequest;
import com.nhom6.motofix.dto.respond.MessageResponse;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

@Slf4j
@Service
public class PasswordRecoveryService {
    static final int OTP_MINUTES = 15;
    private static final int RESEND_SECONDS = 60;
    private static final int SEND_WINDOW_SECONDS = 3600;
    private static final int MAX_SENDS = 5;
    private static final int MAX_ATTEMPTS = 5;
    private static final String INVALID_CODE = "Invalid or expired password reset token";
    private static final Pattern OTP = Pattern.compile("[0-9]{6}");
    private static final Pattern STORED_OTP = Pattern.compile("otp1:([0-5]):([1-5]):([0-9]{1,12}):([A-Za-z0-9_-]{43})");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final AuthSessionService sessions;
    private final EmailService emailService;
    private final Executor mailExecutor;
    private final TransactionTemplate transactions;
    private final SecretKeySpec otpKey;
    private Clock clock = Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    public PasswordRecoveryService(UserRepository users, PasswordEncoder passwords, AuthSessionService sessions,
                                   EmailService emailService, @Qualifier("passwordResetExecutor") Executor mailExecutor,
                                   PlatformTransactionManager transactionManager,
                                   @Value("${jwt.secret}") String secret) {
        this.users = users;
        this.passwords = passwords;
        this.sessions = sessions;
        this.emailService = emailService;
        this.mailExecutor = mailExecutor;
        this.transactions = new TransactionTemplate(transactionManager);
        this.otpKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public MessageResponse requestCode(ForgotPasswordRequest request) {
        String email = normalizeEmail(request.email());
        try {
            mailExecutor.execute(() -> issueAndSend(email));
        } catch (RejectedExecutionException ex) {
            throw new BadRequestException("Hệ thống gửi mã đang bận. Vui lòng thử lại sau ít phút.");
        }
        return new MessageResponse("Nếu email đủ điều kiện, MotoFix sẽ gửi mã OTP. Vui lòng chờ ít nhất 60 giây trước khi yêu cầu mã mới. Mỗi email được gửi tối đa 5 mã trong một giờ.");
    }

    private void issueAndSend(String email) {
        try {
            IssuedCode issued = transactions.execute(status -> issueCode(email));
            if (issued == null) {
                return;
            }
            try {
                emailService.sendPasswordResetEmail(issued.email(), issued.code());
            } catch (MailException ex) {
                log.warn("Password reset email delivery failed ({})", ex.getClass().getSimpleName());
                transactions.executeWithoutResult(status -> users.findByEmailWithLock(email).ifPresent(user -> {
                    StoredCode current = storedCode(user);
                    if (current != null && current.digest().equals(issued.digest())
                            && issued.expiry().equals(user.getPasswordResetTokenExpiry())) {
                        storeCode(user, current.withAttempts(0));
                    }
                }));
            }
        } catch (RuntimeException ex) {
            log.error("Password reset email request could not be processed");
        }
    }

    private IssuedCode issueCode(String email) {
        User user = users.findByEmailWithLock(email).orElse(null);
        if (user == null || !AuthSessionService.accountActive(user)) {
            return null;
        }
        StoredCode previous = storedCode(user);
        Instant now = Instant.now(clock);
        Instant expiry = user.getPasswordResetTokenExpiry();
        if (previous != null && expiry != null
                && now.isBefore(expiry.minus(OTP_MINUTES, ChronoUnit.MINUTES).plusSeconds(RESEND_SECONDS))) {
            return null;
        }
        long nowSeconds = now.getEpochSecond();
        boolean sameWindow = previous != null && nowSeconds < previous.windowStart() + SEND_WINDOW_SECONDS;
        int sends = sameWindow ? previous.sends() + 1 : 1;
        if (sends > MAX_SENDS) {
            return null;
        }
        long windowStart = sameWindow ? previous.windowStart() : nowSeconds;

        String code;
        String digest;
        do {
            code = Integer.toString(1_000_000 + RANDOM.nextInt(1_000_000)).substring(1);
            digest = digest(user.getId(), code);
        } while (previous != null && previous.digest().equals(digest));

        expiry = now.plus(OTP_MINUTES, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MICROS);
        storeCode(user, new StoredCode(MAX_ATTEMPTS, sends, windowStart, digest));
        user.setPasswordResetTokenExpiry(expiry);
        return new IssuedCode(user.getEmail(), code, digest, expiry);
    }

    public MessageResponse resetPassword(ResetPasswordWithTokenRequest request) {
        // Returning the error from the transaction commits a failed OTP attempt before sending HTTP 400.
        String error = transactions.execute(status -> applyReset(request));
        if (error != null) {
            throw new BadRequestException(error);
        }
        return new MessageResponse("Password has been reset successfully");
    }

    private String applyReset(ResetPasswordWithTokenRequest request) {
        User user = users.findByEmailWithLock(normalizeEmail(request.email())).orElse(null);
        if (user == null || !AuthSessionService.accountActive(user)) {
            return INVALID_CODE;
        }
        StoredCode stored = storedCode(user);
        Instant expiry = user.getPasswordResetTokenExpiry();
        if (stored == null || stored.attempts() == 0 || expiry == null) {
            return INVALID_CODE;
        }

        String code = request.token().trim();
        boolean matches = OTP.matcher(code).matches() && MessageDigest.isEqual(
                stored.digest().getBytes(StandardCharsets.US_ASCII),
                digest(user.getId(), code).getBytes(StandardCharsets.US_ASCII));
        if (!Instant.now(clock).isBefore(expiry)) {
            return matches ? "Password reset token has expired" : INVALID_CODE;
        }
        if (!matches) {
            storeCode(user, stored.withAttempts(stored.attempts() - 1));
            return INVALID_CODE;
        }
        if (!request.newPassword().equals(request.confirmPassword())) {
            return "New password and confirmation password do not match";
        }
        if (user.getPasswordHash() != null && passwords.matches(request.newPassword(), user.getPasswordHash())) {
            return "New password must not be the same as the current password";
        }

        user.setPasswordHash(passwords.encode(request.newPassword()));
        if (user.getGoogleSub() != null) {
            user.setAuthProvider("LOCAL_GOOGLE");
        }
        user.setPasswordResetToken(null);
        user.setPasswordResetTokenExpiry(null);
        sessions.invalidateAll(user);
        return null;
    }

    private static StoredCode storedCode(User user) {
        if (user.getPasswordResetToken() == null) {
            return null;
        }
        var matcher = STORED_OTP.matcher(user.getPasswordResetToken());
        return matcher.matches() ? new StoredCode(Integer.parseInt(matcher.group(1)),
                Integer.parseInt(matcher.group(2)), Long.parseLong(matcher.group(3)), matcher.group(4)) : null;
    }

    private static void storeCode(User user, StoredCode code) {
        user.setPasswordResetToken("otp1:" + code.attempts() + ":" + code.sends() + ":"
                + code.windowStart() + ":" + code.digest());
    }

    private String digest(UUID userId, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(otpKey);
            String input = "motofix:password-reset:v1:" + userId + ":" + code;
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(input.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not protect password reset code", ex);
        }
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private record StoredCode(int attempts, int sends, long windowStart, String digest) {
        StoredCode withAttempts(int remaining) {
            return new StoredCode(remaining, sends, windowStart, digest);
        }
    }
    private record IssuedCode(String email, String code, String digest, Instant expiry) {}
}
