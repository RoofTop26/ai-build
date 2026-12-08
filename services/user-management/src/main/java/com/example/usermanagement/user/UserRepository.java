package com.example.usermanagement.user;

import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Access to legacy users: lookups and save (password reset); no delete. */
public interface UserRepository extends Repository<User, Long> {

    Optional<User> findById(Long id);

    /** Lookup on LOWER(TRIM(username)) (data-model.md users.username). */
    @Query("select u from User u where lower(trim(u.username)) = lower(trim(:username))")
    Optional<User> findByNormalizedUsername(@Param("username") String username);

    /** Lookup on LOWER(TRIM(email)); rows with NULL email never match. */
    @Query("select u from User u where lower(trim(u.email)) = lower(trim(:email))")
    Optional<User> findByNormalizedEmail(@Param("email") String email);

    User save(User user);
}
