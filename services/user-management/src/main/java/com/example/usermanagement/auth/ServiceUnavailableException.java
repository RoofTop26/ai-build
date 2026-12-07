package com.example.usermanagement.auth;

/** A dependency the auth flow relies on (e.g. Redis) failed; requests fail closed with 503. */
public class ServiceUnavailableException extends RuntimeException {

    public static final String MESSAGE = "Hệ thống đang bận, vui lòng thử lại sau";

    public ServiceUnavailableException() {
        super(MESSAGE);
    }
}
