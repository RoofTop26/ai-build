package com.example.usermanagement.admin;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AdminRepository extends JpaRepository<Admin, Long> {

    /** Lookup on LOWER(TRIM(username)) (data-model.md admins.username). */
    @Query("select a from Admin a where lower(trim(a.username)) = lower(trim(:username))")
    Optional<Admin> findByNormalizedUsername(@Param("username") String username);
}
