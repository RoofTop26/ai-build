package com.example.usermanagement.mail;

public interface MailSender {

    /** Sends the message; throws {@link MailDeliveryException} when it cannot be handed to the provider. */
    void send(MailMessage message);
}
