package com.example.usermanagement.auth;

import com.example.usermanagement.auth.AuthService.LoginResult;
import com.example.usermanagement.auth.TokenService.IssuedToken;
import com.example.usermanagement.auth.dto.AdminProfile;
import com.example.usermanagement.auth.dto.AuthResponse;
import com.example.usermanagement.auth.dto.LoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** contracts/admin-auth.openapi.yaml: /admin/login, /admin/me. Responses are DTOs only. */
@RestController
@RequestMapping("/admin")
public class AdminAuthController {

    private final AuthService authService;
    private final RefreshCookieFactory cookies;
    private final Clock clock;

    public AdminAuthController(AuthService authService, RefreshCookieFactory cookies, Clock clock) {
        this.authService = authService;
        this.cookies = cookies;
        this.clock = clock;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        LoginResult result = authService.login(request.username(), request.password(), http.getRemoteAddr());
        IssuedToken access = result.tokens().accessToken();
        IssuedToken refresh = result.tokens().refreshToken();
        long millis = Duration.between(clock.instant(), access.expiresAt()).toMillis();
        long expiresIn = Math.max(0, (millis + 999) / 1000);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.create(refresh.value(), refresh.expiresAt()).toString())
                .body(new AuthResponse(access.value(), expiresIn, AdminProfile.of(result.admin())));
    }

    @GetMapping("/me")
    public AdminProfile me(@AuthenticationPrincipal AdminPrincipal principal) {
        return AdminProfile.of(authService.currentAdmin(principal.adminId()));
    }
}
