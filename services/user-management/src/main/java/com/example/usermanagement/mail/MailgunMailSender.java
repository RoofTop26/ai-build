package com.example.usermanagement.mail;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class MailgunMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(MailgunMailSender.class);
    private static final String DEFAULT_BASE_URL = "https://api.mailgun.net";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final URI messagesUri;
    private final String authorization;
    private final String from;
    private final Duration requestTimeout;

    @Autowired
    public MailgunMailSender(MailgunProperties properties) {
        this(properties, REQUEST_TIMEOUT);
    }

    MailgunMailSender(MailgunProperties properties, Duration requestTimeout) {
        requireText(properties.apiKey(), "MAILGUN_API_KEY");
        requireText(properties.domain(), "MAILGUN_DOMAIN");
        requireText(properties.portalUrl(), "PORTAL_URL");
        requireHttpUrl(properties.portalUrl());
        String base = normalizedBase(properties.baseUrl());
        this.messagesUri = URI.create(base + "/v3/" + properties.domain() + "/messages");
        this.authorization = "Basic " + Base64.getEncoder()
                .encodeToString(("api:" + properties.apiKey()).getBytes(StandardCharsets.UTF_8));
        this.from = "no-reply@" + properties.domain();
        this.requestTimeout = requestTimeout;
    }

    private static String normalizedBase(URI baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.toString().strip();
        if (base.isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        String scheme = baseUrl.getScheme();
        boolean httpScheme = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        if (!httpScheme || baseUrl.getHost() == null) {
            throw new IllegalStateException("MAILGUN_BASE_URL must be an http(s) URL with a host");
        }
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    /** The reset link is built from PORTAL_URL, so it must be an absolute http(s) URL with a host. */
    private static void requireHttpUrl(String portalUrl) {
        URI uri;
        try {
            uri = new URI(portalUrl.strip());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("PORTAL_URL must be an absolute http(s) URL with a host");
        }
        String scheme = uri.getScheme();
        boolean httpScheme = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        if (!httpScheme || uri.getHost() == null) {
            throw new IllegalStateException("PORTAL_URL must be an absolute http(s) URL with a host");
        }
    }

    URI messagesUri() {
        return messagesUri;
    }

    private static void requireText(String value, String variable) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(variable + " must be set");
        }
    }

    @Override
    public void send(MailMessage message) {
        String form = field("from", from) + "&" + field("to", message.to()) + "&" + field("subject", message.subject())
                + "&" + field("text", message.text()) + "&" + field("html", message.html())
                // Tracking would rewrite the reset link through Mailgun's redirect domain and expose it there.
                + "&" + field("o:tracking", "no") + "&" + field("o:tracking-clicks", "no")
                + "&" + field("o:tracking-opens", "no");
        HttpRequest request = HttpRequest.newBuilder(messagesUri)
                .timeout(requestTimeout)
                .header("Authorization", authorization)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) {
                log.warn("Mailgun rejected a message with status {}", response.statusCode());
                throw new MailDeliveryException("Mailgun answered with status " + response.statusCode());
            }
        } catch (IOException e) {
            log.warn("Mailgun request failed: {}", e.getClass().getSimpleName());
            throw new MailDeliveryException("Mailgun request failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MailDeliveryException("Mailgun request interrupted", e);
        }
    }

    private static String field(String name, String value) {
        return name + "=" + URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
