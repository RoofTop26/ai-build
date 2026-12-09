package com.example.usermanagement.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MailgunMailSenderTest {

    private HttpServer server;
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> contentType = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private volatile int status = 200;
    private volatile long delayMillis = 0;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getRawPath());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] response = "{\"message\":\"Queued\"}".getBytes(StandardCharsets.UTF_8);
            try {
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            } catch (IOException ignored) {
                // client gave up (timeout test)
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private MailgunProperties props(String apiKey, String domain, String portalUrl) {
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        return new MailgunProperties(apiKey, domain, base, portalUrl);
    }

    private MailgunMailSender sender() {
        return new MailgunMailSender(props("key-123", "mg.example.com", "http://localhost:5174"), Duration.ofSeconds(1));
    }

    private static Map<String, String> parseForm(String form) {
        Map<String, String> fields = new HashMap<>();
        for (String pair : form.split("&")) {
            String[] kv = pair.split("=", 2);
            fields.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return fields;
    }

    @Test
    void postsFormEncodedMessageWithBasicAuth() {
        sender().send(new MailMessage("a@example.com", "Đặt lại mật khẩu", "Xin chào & bạn", "<p>Xin chào</p>"));

        assertThat(method.get()).isEqualTo("POST");
        assertThat(path.get()).isEqualTo("/v3/mg.example.com/messages");
        String expected = "Basic " + Base64.getEncoder().encodeToString("api:key-123".getBytes(StandardCharsets.UTF_8));
        assertThat(authorization.get()).isEqualTo(expected);
        assertThat(contentType.get()).startsWith("application/x-www-form-urlencoded");
        Map<String, String> form = parseForm(body.get());
        assertThat(form).containsEntry("from", "no-reply@mg.example.com")
                .containsEntry("to", "a@example.com")
                .containsEntry("subject", "Đặt lại mật khẩu")
                .containsEntry("text", "Xin chào & bạn")
                .containsEntry("html", "<p>Xin chào</p>");
    }

    @Test
    void disablesClickAndOpenTrackingSoTheResetLinkIsNotRewritten() {
        sender().send(new MailMessage("a@example.com", "s", "t", "h"));

        Map<String, String> form = parseForm(body.get());
        assertThat(form).containsEntry("o:tracking", "no")
                .containsEntry("o:tracking-clicks", "no")
                .containsEntry("o:tracking-opens", "no");
    }

    @Test
    void nonSuccessStatusThrowsMailDeliveryException() {
        status = 401;
        assertThatThrownBy(() -> sender().send(new MailMessage("a@example.com", "s", "t", "h")))
                .isInstanceOf(MailDeliveryException.class);
    }

    @Test
    void slowServerTimesOutWithMailDeliveryException() {
        delayMillis = 3000;
        long start = System.nanoTime();
        assertThatThrownBy(() -> sender().send(new MailMessage("a@example.com", "s", "t", "h")))
                .isInstanceOf(MailDeliveryException.class)
                .hasCauseInstanceOf(java.net.http.HttpTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void blankApiKeyIsRejected() {
        assertThatThrownBy(() -> new MailgunMailSender(props(" ", "d.com", "http://p")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MAILGUN_API_KEY");
    }

    @Test
    void blankDomainIsRejected() {
        assertThatThrownBy(() -> new MailgunMailSender(props("k", "", "http://p")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MAILGUN_DOMAIN");
    }

    @Test
    void blankPortalUrlIsRejected() {
        assertThatThrownBy(() -> new MailgunMailSender(props("k", "d.com", null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PORTAL_URL");
    }

    @Test
    void portalUrlThatIsNotAnAbsoluteHttpUrlIsRejected() {
        for (String bad : new String[] {"portal.example.com", "/reset", "ftp://portal.example.com", "http://",
                "javascript:alert(1)", "http://bad host"}) {
            assertThatThrownBy(() -> new MailgunMailSender(props("k", "d.com", bad)))
                    .as(bad).isInstanceOf(IllegalStateException.class).hasMessageContaining("PORTAL_URL");
        }
    }

    @Test
    void absoluteHttpAndHttpsPortalUrlsAreAccepted() {
        for (String ok : new String[] {"http://localhost:5174", "https://portal.example.com",
                "https://example.com/portal/"}) {
            assertThatCode(() -> new MailgunMailSender(props("k", "d.com", ok))).as(ok).doesNotThrowAnyException();
        }
    }

    @Test
    void blankBaseUrlFallsBackToMailgunDefault() {
        for (URI blank : new URI[] {null, URI.create("")}) {
            MailgunMailSender s = new MailgunMailSender(new MailgunProperties("k", "d.com", blank, "http://p"));
            assertThat(s.messagesUri()).isEqualTo(URI.create("https://api.mailgun.net/v3/d.com/messages"));
        }
    }

    @Test
    void trailingSlashInBaseUrlIsTolerated() {
        MailgunMailSender s = new MailgunMailSender(
                new MailgunProperties("k", "d.com", URI.create("https://api.eu.mailgun.net/"), "http://p"));
        assertThat(s.messagesUri()).isEqualTo(URI.create("https://api.eu.mailgun.net/v3/d.com/messages"));
    }

    @Test
    void baseUrlWithoutSchemeIsRejected() {
        assertThatThrownBy(() -> new MailgunMailSender(
                new MailgunProperties("k", "d.com", URI.create("api.mailgun.net"), "http://p")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MAILGUN_BASE_URL");
    }
}
