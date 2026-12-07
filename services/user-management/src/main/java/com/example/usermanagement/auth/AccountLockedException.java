package com.example.usermanagement.auth;

import java.time.Duration;

/** Sign-in is temporarily locked for this identifier (FR-005); mapped to 429 + Retry-After. */
public class AccountLockedException extends RuntimeException {

    private final Duration retryAfter;

    public AccountLockedException(Duration retryAfter) {
        super(message(retryAfter));
        this.retryAfter = retryAfter;
    }

    /** Whole seconds until sign-in may be retried, rounded up, at least 1. */
    public long retryAfterSeconds() {
        return Math.max(1, (retryAfter.toMillis() + 999) / 1000);
    }

    private static String message(Duration retryAfter) {
        long minutes = Math.max(1, (retryAfter.toMillis() + 59_999) / 60_000);
        return "Bạn đã đăng nhập sai quá nhiều lần. Vui lòng thử lại sau " + minutes + " phút";
    }
}
