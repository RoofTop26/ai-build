package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.usermanagement.mail.MailDeliveryException;
import com.example.usermanagement.mail.MailMessage;
import com.example.usermanagement.mail.MailSender;
import com.example.usermanagement.mail.MailgunProperties;
import com.example.usermanagement.passwordreset.PasswordResetMailer;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class PasswordResetMailerTest {

    private final MailSender sender = mock(MailSender.class);

    private PasswordResetMailer mailer(String portalUrl) {
        return new PasswordResetMailer(sender,
                new MailgunProperties("key", "mg.example.com", URI.create("https://api.mailgun.net"), portalUrl));
    }

    @Test
    void buildsVietnameseMailWithLinkInTextAndHtml() {
        mailer("https://portal.example.com").sendResetLink("alice@example.com", "TOKEN123");

        ArgumentCaptor<MailMessage> captor = ArgumentCaptor.forClass(MailMessage.class);
        verify(sender).send(captor.capture());
        MailMessage m = captor.getValue();
        String link = "https://portal.example.com/reset-password#token=TOKEN123";
        assertThat(m.to()).isEqualTo("alice@example.com");
        assertThat(m.subject()).isEqualTo("Đặt lại mật khẩu");
        for (String body : new String[] {m.text(), m.html()}) {
            assertThat(body).contains(link, "15 phút", "Nếu bạn không yêu cầu, hãy bỏ qua email này.");
        }
    }

    @Test
    void toleratesTrailingSlashOnPortalUrl() {
        mailer("https://portal.example.com/").sendResetLink("a@b.c", "T");

        ArgumentCaptor<MailMessage> captor = ArgumentCaptor.forClass(MailMessage.class);
        verify(sender).send(captor.capture());
        assertThat(captor.getValue().text()).contains("https://portal.example.com/reset-password#token=T")
                .doesNotContain("com//reset");
    }

    @Test
    void deliveryFailureIsLoggedWithDomainOnly(CapturedOutput output) {
        doThrow(new MailDeliveryException("boom")).when(sender).send(any());

        mailer("https://portal.example.com").sendResetLink("alice.secret@example.org", "SECRETTOKEN");

        assertThat(output.getAll()).contains("WARN").contains("example.org")
                .doesNotContain("SECRETTOKEN").doesNotContain("alice.secret");
    }
}
