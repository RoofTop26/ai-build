package com.example.usermanagement.passwordreset;

import java.time.Duration;

/** Per-IP forgot-password limit exceeded; mapped to 429 with a {@code Retry-After} header. */
public class TooManyRequestsException extends RuntimeException {

    private final Duration retryAfter;

    public TooManyRequestsException(Duration retryAfter) {
        super("Bạn đã gửi quá nhiều yêu cầu. Vui lòng thử lại sau.");
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
