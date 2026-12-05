package com.nhom6.motofix.service;

import jakarta.mail.MessagingException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;

@Service
public class SmtpEmailService implements EmailService {
    private final JavaMailSender sender;
    private final String from;
    private final String password;
    private final String fromName;

    public SmtpEmailService(JavaMailSender sender,
                            @Value("${spring.mail.username}") String from,
                            @Value("${spring.mail.password}") String password,
                            @Value("${MAIL_FROM_NAME:MotoFix Support}") String fromName) {
        this.sender = sender;
        this.from = from;
        this.password = password;
        this.fromName = fromName;
    }

    @Override
    public void sendPasswordResetEmail(String toEmail, String otp) {
        if (from.isBlank() || password.isBlank()) {
            throw new MailPreparationException("Password reset SMTP credentials are missing");
        }
        var message = sender.createMimeMessage();
        try {
            var mail = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            mail.setFrom(from, fromName);
            mail.setTo(toEmail);
            mail.setSubject("MotoFix | Mã OTP đặt lại mật khẩu");
            mail.setText("""
                    MotoFix Support

                    Mã OTP đặt lại mật khẩu của bạn: %s
                    Mã có hiệu lực trong %d phút và dùng được một lần.
                    Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này.
                    Vui lòng không chia sẻ mã với bất kỳ ai.
                    """.formatted(otp, PasswordRecoveryService.OTP_MINUTES), """
                    <!doctype html>
                    <html lang="vi">
                    <body style="margin:0;padding:24px;background:#f1f5f9;color:#172033;font-family:Arial,sans-serif">
                      <div style="max-width:520px;margin:auto;border-radius:12px;overflow:hidden;background:#fff">
                        <div style="background:#16345b;color:#fff;padding:20px 24px;font-size:22px;font-weight:bold">MotoFix</div>
                        <div style="padding:24px;line-height:1.55">
                          <h1 style="margin:0 0 16px;font-size:22px">Đặt lại mật khẩu</h1>
                          <p>Nhập mã OTP bên dưới trên trang đặt lại mật khẩu MotoFix.</p>
                          <p style="background:#eaf2ff;border-radius:8px;padding:14px;text-align:center;font-size:30px;letter-spacing:6px;font-weight:bold;color:#16345b">%s</p>
                          <p>Mã có hiệu lực trong <strong>%d phút</strong> và dùng được một lần.</p>
                          <p>Vui lòng không chia sẻ mã với bất kỳ ai. Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này.</p>
                          <p style="color:#475569">MotoFix Support</p>
                        </div>
                      </div>
                    </body>
                    </html>
                    """.formatted(otp, PasswordRecoveryService.OTP_MINUTES));
        } catch (MessagingException | UnsupportedEncodingException ex) {
            throw new MailPreparationException("Could not prepare password reset email");
        }
        sender.send(message);
    }
}
