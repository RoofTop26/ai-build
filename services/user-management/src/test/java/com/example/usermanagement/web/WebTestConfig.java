package com.example.usermanagement.web;

import com.example.usermanagement.auth.RefreshCookieFactory;
import com.example.usermanagement.auth.SessionResponses;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.config.AuthProperties;
import com.example.usermanagement.config.BeansConfig;
import com.example.usermanagement.config.PasswordResetProperties;
import com.example.usermanagement.config.SecurityConfig;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** Security + token beans for @WebMvcTest slices (no database). */
@TestConfiguration
@EnableConfigurationProperties({AuthProperties.class, PasswordResetProperties.class})
@Import({SecurityConfig.class, BeansConfig.class, TokenService.class, RefreshCookieFactory.class,
        SessionResponses.class})
public class WebTestConfig {

    /** No Redis in web slices: sessions are not revoked unless a test stubs this mock (reset it afterwards). */
    @Bean
    SessionRevocationService sessionRevocationService() {
        return Mockito.mock(SessionRevocationService.class);
    }
}
