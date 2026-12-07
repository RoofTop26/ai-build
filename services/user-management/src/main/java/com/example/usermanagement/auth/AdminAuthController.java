package com.example.usermanagement.auth;

import com.example.usermanagement.auth.AuthService.LoginResult;
import com.example.usermanagement.auth.TokenService.IssuedToken;
import com.example.usermanagement.auth.dto.AdminProfile;
import com.example.usermanagement.auth.dto.AuthResponse;
import com.example.usermanagement.auth.dto.LoginRequest;
import com.example.usermanagement.error.ErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** contracts/admin-auth.openapi.yaml: /admin/login, /admin/refresh, /admin/logout, /admin/me. Responses are DTOs only. */
@RestController
@RequestMapping("/admin")
public class AdminAuthController {

    /** CSRF guard for the cookie-authenticated refresh endpoint (research R4). */
    static final String REQUESTED_WITH = "admin-portal";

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
        return sessionResponse(authService.login(request.username(), request.password(), http.getRemoteAddr()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = RefreshCookieFactory.NAME, required = false) String refreshToken,
            @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
            HttpServletRequest http) {
        if (!REQUESTED_WITH.equals(requestedWith)) {
            throw new RefreshRejectedException(false);
        }
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new RefreshRejectedException(true);
        }
        return sessionResponse(authService.refresh(refreshToken, http.getRemoteAddr()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AdminPrincipal principal, HttpServletRequest http) {
        authService.logout(principal, http.getRemoteAddr());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear().toString()).build();
    }

    @GetMapping("/me")
    public AdminProfile me(@AuthenticationPrincipal AdminPrincipal principal) {
        return AdminProfile.of(authService.currentAdmin(principal.adminId()));
    }

    @ExceptionHandler(RefreshRejectedException.class)
    ResponseEntity<ErrorResponse> refreshRejected(RefreshRejectedException e) {
        var response = ResponseEntity.status(HttpStatus.UNAUTHORIZED);
        if (e.clearCookie()) {
            response.header(HttpHeaders.SET_COOKIE, cookies.clear().toString());
        }
        return response.body(new ErrorResponse(RefreshRejectedException.MESSAGE));
    }

    private ResponseEntity<AuthResponse> sessionResponse(LoginResult result) {
        IssuedToken access = result.tokens().accessToken();
        IssuedToken refresh = result.tokens().refreshToken();
        long millis = Duration.between(clock.instant(), access.expiresAt()).toMillis();
        long expiresIn = Math.max(0, (millis + 999) / 1000);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.create(refresh.value(), refresh.expiresAt()).toString())
                .body(new AuthResponse(access.value(), expiresIn, AdminProfile.of(result.admin())));
    }
}
