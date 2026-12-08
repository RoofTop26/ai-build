package com.example.usermanagement.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import com.example.usermanagement.auth.AdminAuthController;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.support.TestJwt;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** T032: who may reach /admin/**. */
@WebMvcTest(controllers = AdminAuthController.class, properties = {
        "auth.jwt.secret=" + TestJwt.SECRET, "auth.cors.allowed-origins=http://localhost:5173"})
@Import(WebTestConfig.class)
class SecurityRulesTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    TokenService tokens;

    @MockitoBean
    AuthService authService;

    private String adminToken() {
        when(authService.currentAccount(AccountRealm.ADMIN, 1L))
                .thenReturn(new AuthAccount(1L, "admin", null, "$2a$10$x", true));
        return tokens.issueForLogin(AccountRealm.ADMIN, 1L).accessToken().value();
    }

    @Test
    void noTokenIs401WithStandardBody() throws Exception {
        mvc.perform(get("/admin/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Bạn chưa đăng nhập hoặc phiên đăng nhập đã hết hạn"));
    }

    @Test
    void malformedTokenIs401() throws Exception {
        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Basic YWRtaW46YWRtaW4="))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredTokenIs401() throws Exception {
        String expired = TestJwt.access("ADMIN", Instant.now().minusSeconds(60));
        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshTokenUsedAsBearerIs401() throws Exception {
        String refresh = tokens.issueForLogin(AccountRealm.ADMIN, 1L).refreshToken().value();
        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + refresh))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithoutRoleIs401() throws Exception {
        String noRole = TestJwt.access(null, Instant.now().plusSeconds(600));
        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + noRole))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void nonAdminRoleIs403() throws Exception {
        String user = TestJwt.access("USER", Instant.now().plusSeconds(600));
        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + user))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Bạn không có quyền truy cập"));
    }

    @Test
    void adminTokenReachesMe() throws Exception {
        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void noOtherAdminEndpointIsPublic() throws Exception {
        mvc.perform(post("/admin/admins").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"x\",\"password\":\"y\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/anything-else")).andExpect(status().isUnauthorized());
    }

    @Test
    void loginIsPublic() throws Exception {
        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void corsAllowsOnlyTheConfiguredOriginWithCredentials() throws Exception {
        mvc.perform(options("/admin/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
        mvc.perform(options("/admin/login")
                        .header(HttpHeaders.ORIGIN, "http://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden());
    }
}
