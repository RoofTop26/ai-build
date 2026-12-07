package com.example.usermanagement.admin;

import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * Admins as Spring Security users. Also replaces Spring Boot's default in-memory user, so no
 * "generated security password" is created or logged.
 */
@Service
public class AdminUserDetailsService implements UserDetailsService {

    private final AdminRepository admins;

    public AdminUserDetailsService(AdminRepository admins) {
        this.admins = admins;
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        Admin admin = admins.findByNormalizedUsername(username)
                .filter(a -> a.getPassword() != null)
                .orElseThrow(() -> new UsernameNotFoundException("not found"));
        return User.withUsername(admin.getUsername())
                .password(admin.getPassword())
                .roles("ADMIN")
                .disabled(!admin.isActive())
                .build();
    }
}
