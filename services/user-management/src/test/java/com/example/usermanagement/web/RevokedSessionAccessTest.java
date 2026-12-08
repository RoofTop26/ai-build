package com.example.usermanagement.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import com.example.usermanagement.auth.AdminAuthController;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.auth.UserAuthController;
import com.example.usermanagement.auth.TokenService.TokenPair;
import com.example.usermanagement.support.TestJwt;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** T045: an access token whose session was revoked is rejected on every /admin/** request. */
@WebMvcTest(controllers = {AdminAuthController.class, UserAuthController.class}, properties = "auth.jwt.secret=" + TestJwt.SECRET)
@Import(WebTestConfig.class)
class RevokedSessionAccessTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    TokenService tokens;

    @Autowired
    SessionRevocationService revocations;

    @MockitoBean
    AuthService authService;

    @AfterEach
    void resetRevocations() {
        Mockito.reset(revocations);
    }

    private TokenPair session() {
        when(authService.currentAccount(AccountRealm.ADMIN, 1L))
                .thenReturn(new AuthAccount(1L, "admin", null, "$2a$10$x", true));
        return tokens.issueForLogin(AccountRealm.ADMIN, 1L);
    }

    @Test
    void activeSessionIsAccepted() throws Exception {
        TokenPair pair = session();

        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + pair.accessToken().value()))
                .andExpect(status().isOk());
    }

    @Test
    void revokedSessionIs401() throws Exception {
        TokenPair pair = session();
        when(revocations.isSessionRevoked(pair.sessionId())).thenReturn(true);

        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + pair.accessToken().value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Bạn chưa đăng nhập hoặc phiên đăng nhập đã hết hạn"));
    }

    @Test
    void revokedUserSessionIs401OnThePortal() throws Exception {
        when(authService.currentAccount(AccountRealm.USER, 2L))
                .thenReturn(new AuthAccount(2L, "alice", "Alice", "$2a$10$x", true));
        TokenPair pair = tokens.issueForLogin(AccountRealm.USER, 2L);

        mvc.perform(get("/portal/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + pair.accessToken().value()))
                .andExpect(status().isOk());

        when(revocations.isSessionRevoked(pair.sessionId())).thenReturn(true);
        mvc.perform(get("/portal/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + pair.accessToken().value()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenIssuedBeforeTheAccountCutoffIs401AndOneIssuedAfterIs200() throws Exception {
        when(authService.currentAccount(AccountRealm.USER, 2L))
                .thenReturn(new AuthAccount(2L, "alice", "Alice", "$2a$10$x", true));
        TokenPair pair = tokens.issueForLogin(AccountRealm.USER, 2L);
        Instant iat = tokens.parseAccess(pair.accessToken().value()).issuedAt();

        when(revocations.isRevokedByCutoff(AccountRealm.USER, 2L, iat)).thenReturn(true);
        mvc.perform(get("/portal/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + pair.accessToken().value()))
                .andExpect(status().isUnauthorized());

        when(revocations.isRevokedByCutoff(AccountRealm.USER, 2L, iat)).thenReturn(false);
        mvc.perform(get("/portal/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + pair.accessToken().value()))
                .andExpect(status().isOk());
    }

    @Test
    void revocationStoreDownFailsClosedWith503()throws Exception {
        TokenPair pair = session();
        when(revocations.isSessionRevoked(pair.sessionId())).thenThrow(new ServiceUnavailableException());

        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + pair.accessToken().value()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("Hệ thống đang bận, vui lòng thử lại sau"));
    }
}
