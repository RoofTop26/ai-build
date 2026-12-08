package com.example.usermanagement.user;

import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Read-only access to legacy users (no save/delete: the table is reused unchanged). */
public interface UserRepository extends Repository<User, Long> {

    Optional<User> findById(Long id);

    /** Lookup on LOWER(TRIM(username)) (data-model.md users.username). */
    @Query("select u from User u where lower(trim(u.username)) = lower(trim(:username))")
    Optional<User> findByNormalizedUsername(@Param("username") String username);
}
