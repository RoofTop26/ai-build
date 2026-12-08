package com.example.usermanagement.passwordreset;

import com.example.usermanagement.mail.MailDeliveryException;
import com.example.usermanagement.mail.MailMessage;
import com.example.usermanagement.mail.MailSender;
import com.example.usermanagement.mail.MailgunProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/** Builds and sends the reset mail off the request thread. Never logs the token, link or local part. */
@Component
public class PasswordResetMailer {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetMailer.class);
    private static final String SUBJECT = "Đặt lại mật khẩu";
    private static final String IGNORE = "Nếu bạn không yêu cầu, hãy bỏ qua email này.";

    private final MailSender sender;
    private final String portalUrl;

    public PasswordResetMailer(MailSender sender, MailgunProperties props) {
        this.sender = sender;
        String url = props.portalUrl() == null ? "" : props.portalUrl().trim();
        this.portalUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    @Async("mailExecutor")
    public void sendResetLink(String to, String token) {
        String link = portalUrl + "/reset-password#token=" + token;
        String text = "Bạn vừa yêu cầu đặt lại mật khẩu. Mở liên kết sau để đặt mật khẩu mới (có hiệu lực trong 15 phút):\n\n"
                + link + "\n\n" + IGNORE;
        String safeLink = HtmlUtils.htmlEscape(link);
        String html = "<p>Bạn vừa yêu cầu đặt lại mật khẩu. Nhấn vào liên kết bên dưới để đặt mật khẩu mới "
                + "(có hiệu lực trong 15 phút):</p><p><a href=\"" + safeLink + "\">" + safeLink + "</a></p><p>"
                + IGNORE + "</p>";
        try {
            sender.send(new MailMessage(to == null ? null : to.trim(), SUBJECT, text, html));
        } catch (MailDeliveryException e) {
            log.warn("Password reset mail could not be sent to a recipient at {}", domainOf(to));
        }
    }

    private static String domainOf(String address) {
        int at = address == null ? -1 : address.lastIndexOf('@');
        return at < 0 ? "unknown domain" : address.substring(at + 1).trim();
    }
}
