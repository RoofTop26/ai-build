package com.example.usermanagement.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import com.example.usermanagement.auth.AdminAuthController;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.InvalidCredentialsException;
import com.example.usermanagement.auth.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** T022: POST /admin/login contract (contracts/admin-auth.openapi.yaml). */
@WebMvcTest(controllers = AdminAuthController.class,
        properties = "auth.jwt.secret=" + com.example.usermanagement.support.TestJwt.SECRET)
@Import(WebTestConfig.class)
class AdminLoginControllerTest {

    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuuAbCdEfGhIjKlMnOpQrStUvWxYz012345";

    @Autowired
    MockMvc mvc;

    @Autowired
    TokenService tokens;

    @MockitoBean
    AuthService authService;

    private AuthAccount admin() {
        return new AuthAccount(1L, "admin", null, HASH, true);
    }

    private static String body(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
    }

    @Test
    void successReturnsTokenProfileAndRefreshCookie() throws Exception {
        when(authService.login(eq(AccountRealm.ADMIN), eq("admin"), eq("secret"), any()))
                .thenReturn(new AuthService.LoginResult(admin(), tokens.issueForLogin(AccountRealm.ADMIN, 1L)));

        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content(body("admin", "secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.admin.id").value(1))
                .andExpect(jsonPath("$.admin.username").value("admin"))
                .andExpect(jsonPath("$.admin.role").value("ADMIN"))
                .andExpect(jsonPath("$.admin.password").doesNotExist())
                .andExpect(content().string(not(containsString(HASH))))
                .andExpect(header().string("Set-Cookie", containsString("admin_refresh=")))
                .andExpect(header().string("Set-Cookie", containsString("HttpOnly")))
                .andExpect(header().string("Set-Cookie", containsString("Secure")))
                .andExpect(header().string("Set-Cookie", containsString("SameSite=Strict")))
                .andExpect(header().string("Set-Cookie", containsString("Path=/admin")));
    }

    @Test
    void invalidCredentialsReturnGeneric401() throws Exception {
        when(authService.login(any(), anyString(), anyString(), any())).thenThrow(new InvalidCredentialsException());

        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content(body("admin", "wrong")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Tên đăng nhập hoặc mật khẩu không đúng"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void blankUsernameOrPasswordReturns400() throws Exception {
        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content(body(" ", "secret")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isString());
        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content(body("admin", "")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        verify(authService, never()).login(any(), anyString(), anyString(), any());
    }

    @Test
    void passwordOver72BytesReturns400NotServerError() throws Exception {
        String vietnamese = "mậtkhẩuđặcbiệt".repeat(4); // ~56 chars, > 72 bytes in UTF-8
        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content(body("admin", vietnamese)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isString());
        verify(authService, never()).login(any(), anyString(), anyString(), any());
    }
}
