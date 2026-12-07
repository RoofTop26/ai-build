package com.example.usermanagement.auth;

/** Unknown username, wrong password or deactivated account: always the same message (FR-003). */
public class InvalidCredentialsException extends RuntimeException {

    public static final String MESSAGE = "Tên đăng nhập hoặc mật khẩu không đúng";

    public InvalidCredentialsException() {
        super(MESSAGE);
    }
}
