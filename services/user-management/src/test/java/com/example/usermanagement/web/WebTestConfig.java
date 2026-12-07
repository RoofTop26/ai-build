package com.example.usermanagement.web;

import com.example.usermanagement.auth.RefreshCookieFactory;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.config.AuthProperties;
import com.example.usermanagement.config.BeansConfig;
import com.example.usermanagement.config.SecurityConfig;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

/** Security + token beans for @WebMvcTest slices (no database). */
@TestConfiguration
@EnableConfigurationProperties(AuthProperties.class)
@Import({SecurityConfig.class, BeansConfig.class, TokenService.class, RefreshCookieFactory.class})
public class WebTestConfig {
}
