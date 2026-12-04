package vn.edu.hcmue.nckh.mail;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MailServiceTest {

    @Test
    void sendOtpMail_MissingSender_FailsClosed() {
        MailService service = new MailService(null, "mailpit", "no-reply@example.invalid", false, "");
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.sendOtpMail("alice@example.invalid", "123456", 5)
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("MAIL_DELIVERY_FAILED", ex.getErrorCode());
    }

    @Test
    void sendOtpMail_AllowlistEnabled_BlocksUnlistedAndAllowsListed() {
        JavaMailSender sender = mock(JavaMailSender.class);
        MailService service = new MailService(
                sender,
                "smtp.example.invalid",
                "no-reply@example.invalid",
                true,
                "allowed@example.invalid, second@example.invalid"
        );

        BusinessException blocked = assertThrows(
                BusinessException.class,
                () -> service.sendOtpMail("other@example.invalid", "654321", 5)
        );
        assertEquals(HttpStatus.FORBIDDEN, blocked.getStatus());
        assertEquals("RECIPIENT_NOT_ALLOWLISTED", blocked.getErrorCode());
        verify(sender, never()).send(any(SimpleMailMessage.class));

        service.sendOtpMail("allowed@example.invalid", "654321", 5);
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender, times(1)).send(captor.capture());

        SimpleMailMessage msg = captor.getValue();
        assertNotNull(msg.getSubject());
        assertFalse(msg.getSubject().contains("654321"), "OTP must not be placed in email subject");
        assertNotNull(msg.getText());
        assertTrue(msg.getText().contains("654321"));
        assertTrue(msg.getText().contains("dự án cá nhân"));
    }

    @Test
    void sendOtpMail_SmtpException_FailsClosed() {
        JavaMailSender sender = mock(JavaMailSender.class);
        doThrow(new MailSendException("SMTP unreachable")).when(sender).send(any(SimpleMailMessage.class));

        MailService service = new MailService(sender, "smtp.example.invalid", "no-reply@example.invalid", false, "");
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.sendOtpMail("alice@example.invalid", "999888", 5)
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("MAIL_DELIVERY_FAILED", ex.getErrorCode());
    }
}
