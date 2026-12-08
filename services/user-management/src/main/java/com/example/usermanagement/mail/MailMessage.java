package com.example.usermanagement.mail;

public record MailMessage(String to, String subject, String text, String html) {
}
