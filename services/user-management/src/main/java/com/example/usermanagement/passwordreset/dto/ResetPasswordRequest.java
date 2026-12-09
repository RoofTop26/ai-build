package com.example.usermanagement.passwordreset.dto;

import com.example.usermanagement.auth.dto.MaxUtf8Bytes;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** POST /portal/reset-password body; BCrypt only reads 72 bytes, so longer passwords are rejected. */
public record ResetPasswordRequest(
        @NotBlank String token,
        @NotNull @Size(min = 6) @MaxUtf8Bytes(72) String newPassword) {
}
