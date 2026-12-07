package com.example.usermanagement.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration(proxyBeanMethods = false)
public class BeansConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    AuthProperties.Jwt jwtProperties(AuthProperties properties) {
        return properties.jwt();
    }

    @Bean
    AuthProperties.Lockout lockoutProperties(AuthProperties properties) {
        return properties.lockout();
    }
}
