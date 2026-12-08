package com.example.usermanagement.passwordreset;

/** The reset link is malformed, expired, already used or no longer matches the account. */
public class InvalidResetTokenException extends RuntimeException {

    public InvalidResetTokenException() {
        super("invalid reset token");
    }
}
