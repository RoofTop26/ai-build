package com.example.usermanagement.auth;

import java.util.Optional;

/** Reads the accounts of one realm (research U1). One implementation per realm. */
public interface AccountDirectory {

    AccountRealm realm();

    /** Lookup on {@code LOWER(TRIM(username))}; the argument is already normalized. */
    Optional<AuthAccount> findByNormalizedUsername(String username);

    Optional<AuthAccount> findById(long id);
}
