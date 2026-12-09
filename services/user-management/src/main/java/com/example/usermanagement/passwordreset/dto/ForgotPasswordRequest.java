package com.example.usermanagement.passwordreset.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** POST /portal/forgot-password body; the email is trimmed before validation. */
public record ForgotPasswordRequest(@NotBlank @Email @Size(max = 255) String email) {

    public ForgotPasswordRequest {
        email = email == null ? null : email.trim();
    }
}
