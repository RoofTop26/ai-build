package com.example.usermanagement.auth;

import com.example.usermanagement.auth.dto.LoginRequest;
import com.example.usermanagement.auth.dto.UserAuthResponse;
import com.example.usermanagement.auth.dto.UserProfile;
import com.example.usermanagement.error.ErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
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

/**
 * contracts/user-auth.openapi.yaml: /portal/login, /portal/refresh, /portal/logout, /portal/me. Responses are DTOs
 * only.
 */
@RestController
@RequestMapping("/portal")
public class UserAuthController {

    private static final AccountRealm REALM = AccountRealm.USER;

    /** CSRF guard for the cookie-authenticated refresh endpoint (constitution II; 002 research U2). */
    static final String REQUESTED_WITH = REALM.requestedWith();

    private final AuthService authService;
    private final SessionResponses responses;

    public UserAuthController(AuthService authService, SessionResponses responses) {
        this.authService = authService;
        this.responses = responses;
    }

    @PostMapping("/login")
    public ResponseEntity<UserAuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        return session(authService.login(REALM, request.username(), request.password(), http.getRemoteAddr()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<UserAuthResponse> refresh(
            @CookieValue(name = "user_refresh", required = false) String refreshToken,
            @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
            HttpServletRequest http) {
        if (!REQUESTED_WITH.equals(requestedWith)) {
            throw new RefreshRejectedException(false);
        }
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new RefreshRejectedException(true);
        }
        return session(authService.refresh(REALM, refreshToken, http.getRemoteAddr()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AccountPrincipal principal, HttpServletRequest http) {
        authService.logout(principal, http.getRemoteAddr());
        return responses.signedOut(REALM);
    }

    @GetMapping("/me")
    public UserProfile me(@AuthenticationPrincipal AccountPrincipal principal) {
        return UserProfile.of(authService.currentAccount(REALM, principal.accountId()));
    }

    @ExceptionHandler(RefreshRejectedException.class)
    ResponseEntity<ErrorResponse> refreshRejected(RefreshRejectedException e) {
        return responses.refreshRejected(REALM, e);
    }

    private ResponseEntity<UserAuthResponse> session(AuthService.LoginResult result) {
        return responses.session(REALM, result,
                (token, expiresIn, account) -> new UserAuthResponse(token, expiresIn, UserProfile.of(account)));
    }
}
