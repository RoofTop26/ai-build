package com.example.usermanagement.auth;

/**
 * Correct password, but the account is not activated (002 research U3). Only raised for realms that reveal it
 * ({@link AccountRealm#revealInactive()}), and only after the password was verified, so the status is never
 * disclosed to someone without the password.
 */
public class AccountInactiveException extends RuntimeException {

    public static final String MESSAGE = "Tài khoản chưa được kích hoạt";

    public AccountInactiveException() {
        super(MESSAGE);
    }
}
