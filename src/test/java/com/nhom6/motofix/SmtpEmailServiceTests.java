package com.nhom6.motofix;

import com.nhom6.motofix.service.SmtpEmailService;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SmtpEmailServiceTests {
    @Test
    void buildsVietnameseHtmlAndPlainTextWithTheSameCode() throws Exception {
        var sender = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(sender.createMimeMessage()).thenReturn(message);
        var email = new SmtpEmailService(sender, "sender@example.test", "test-only", "MotoFix Support");

        email.sendPasswordResetEmail("recipient@example.test", "012345");
        verify(sender).send(message);
        message.saveChanges();

        assertEquals("MotoFix | Mã OTP đặt lại mật khẩu", message.getSubject());
        assertEquals("MotoFix Support", ((InternetAddress) message.getFrom()[0]).getPersonal());
        assertEquals("recipient@example.test", message.getAllRecipients()[0].toString());
        var mixed = (Multipart) message.getContent();
        var related = (Multipart) mixed.getBodyPart(0).getContent();
        var alternatives = (Multipart) related.getBodyPart(0).getContent();
        assertTrue(alternatives.getBodyPart(0).isMimeType("text/plain"));
        assertTrue(alternatives.getBodyPart(1).isMimeType("text/html"));
        for (int part = 0; part < alternatives.getCount(); part++) {
            String content = (String) alternatives.getBodyPart(part).getContent();
            assertTrue(content.contains("012345"));
            assertTrue(content.contains("15 phút"));
        }
    }

    @Test
    void missingCredentialsDoNotAttemptDelivery() {
        var sender = mock(JavaMailSender.class);
        var email = new SmtpEmailService(sender, "sender@example.test", "", "MotoFix Support");
        assertThrows(MailPreparationException.class,
                () -> email.sendPasswordResetEmail("recipient@example.test", "012345"));
        verifyNoInteractions(sender);
    }
}
