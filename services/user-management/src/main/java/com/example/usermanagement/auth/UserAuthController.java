package com.example.usermanagement.auth;

import com.example.usermanagement.auth.dto.LoginRequest;
import com.example.usermanagement.auth.dto.UserAuthResponse;
import com.example.usermanagement.auth.dto.UserProfile;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** contracts/user-auth.openapi.yaml: /portal/login, /portal/me. Responses are DTOs only. */
@RestController
@RequestMapping("/portal")
public class UserAuthController {

    private static final AccountRealm REALM = AccountRealm.USER;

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

    @GetMapping("/me")
    public UserProfile me(@AuthenticationPrincipal AccountPrincipal principal) {
        return UserProfile.of(authService.currentAccount(REALM, principal.accountId()));
    }

    private ResponseEntity<UserAuthResponse> session(AuthService.LoginResult result) {
        return responses.session(REALM, result,
                (token, expiresIn, account) -> new UserAuthResponse(token, expiresIn, UserProfile.of(account)));
    }
}
