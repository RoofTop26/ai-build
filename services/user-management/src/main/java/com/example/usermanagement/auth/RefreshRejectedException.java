package com.example.usermanagement.auth;

/**
 * The refresh request cannot renew the session (401). {@code clearCookie} is false only when the browser may
 * already hold a newer, valid cookie (reuse inside the grace window, or a request without the custom header),
 * so the response must not overwrite it.
 */
public class RefreshRejectedException extends RuntimeException {

    public static final String MESSAGE = "Bạn chưa đăng nhập hoặc phiên đăng nhập đã hết hạn";

    private final boolean clearCookie;

    public RefreshRejectedException(boolean clearCookie) {
        super(MESSAGE);
        this.clearCookie = clearCookie;
    }

    public boolean clearCookie() {
        return clearCookie;
    }
}
