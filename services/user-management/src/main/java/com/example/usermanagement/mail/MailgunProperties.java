package com.example.usermanagement.mail;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("mailgun")
public record MailgunProperties(String apiKey, String domain, URI baseUrl, String portalUrl) {
}
