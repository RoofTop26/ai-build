package com.example.usermanagement.user;

/** Legacy {@code users.status} values (MySQL ENUM, data-model.md users.status). Only ACTIVE may sign in. */
public enum UserStatus {
    ACTIVE,
    INACTIVE
}
