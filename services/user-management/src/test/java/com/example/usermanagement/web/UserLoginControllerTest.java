package com.example.usermanagement.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.auth.AccountInactiveException;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.InvalidCredentialsException;
import com.example.usermanagement.auth.InvalidTokenException;
import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.auth.UserAuthController;
import com.example.usermanagement.support.TestJwt;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** T023 (002): POST /portal/login and GET /portal/me (contracts/user-auth.openapi.yaml). */
@WebMvcTest(controllers = UserAuthController.class, properties = "auth.jwt.secret=" + TestJwt.SECRET)
@Import(WebTestConfig.class)
class UserLoginControllerTest {

    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuuAbCdEfGhIjKlMnOpQrStUvWxYz012345";

    @Autowired
    MockMvc mvc;

    @Autowired
    TokenService tokens;

    @MockitoBean
    AuthService authService;

    private static AuthAccount alice() {
        return new AuthAccount(7L, "alice", "Alice Nguyễn", HASH, true);
    }

    private static String body(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
    }

    private org.springframework.test.web.servlet.ResultActions login(String username, String password)
            throws Exception {
        return mvc.perform(post("/portal/login").contentType(MediaType.APPLICATION_JSON).content(body(username, password)));
    }

    @Test
    void successReturnsTokenUserProfileAndUserRefreshCookie() throws Exception {
        when(authService.login(eq(AccountRealm.USER), eq("alice"), eq("secret"), any()))
                .thenReturn(new AuthService.LoginResult(alice(), tokens.issueForLogin(AccountRealm.USER, 7L)));

        login("alice", "secret")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.user.id").value(7))
                .andExpect(jsonPath("$.user.username").value("alice"))
                .andExpect(jsonPath("$.user.name").value("Alice Nguyễn"))
                .andExpect(jsonPath("$.user.role").value("USER"))
                .andExpect(jsonPath("$.user.password").doesNotExist())
                .andExpect(jsonPath("$.admin").doesNotExist())
                .andExpect(content().string(not(containsString(HASH))))
                .andExpect(header().string("Set-Cookie", containsString("user_refresh=")))
                .andExpect(header().string("Set-Cookie", containsString("HttpOnly")))
                .andExpect(header().string("Set-Cookie", containsString("Secure")))
                .andExpect(header().string("Set-Cookie", containsString("SameSite=Strict")))
                .andExpect(header().string("Set-Cookie", containsString("Path=/portal")));
    }

    @Test
    void unknownUsernameAndWrongPasswordGetTheIdenticalGeneric401() throws Exception {
        when(authService.login(any(), anyString(), anyString(), any())).thenThrow(new InvalidCredentialsException());

        String unknown = login("ghost", "secret")
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andReturn().getResponse().getContentAsString();
        String wrong = login("alice", "wrong")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Tên đăng nhập hoặc mật khẩu không đúng"))
                .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(unknown).isEqualTo(wrong);
    }

    @Test
    void inactiveAccountWithCorrectPasswordGets403WithoutSession() throws Exception {
        when(authService.login(any(), anyString(), anyString(), any())).thenThrow(new AccountInactiveException());

        login("pending", "secret")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Tài khoản chưa được kích hoạt"))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void blankFieldsReturn400WithoutCallingTheService() throws Exception {
        login(" ", "secret").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isString());
        login("alice", "").andExpect(status().isBadRequest());
        mvc.perform(post("/portal/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        verify(authService, never()).login(any(), anyString(), anyString(), any());
    }

    @Test
    void passwordOver72BytesReturns400() throws Exception {
        login("alice", "mậtkhẩuđặcbiệt".repeat(4)).andExpect(status().isBadRequest());
        verify(authService, never()).login(any(), anyString(), anyString(), any());
    }

    @Test
    void redisDownReturns503AndNoSession() throws Exception {
        when(authService.login(any(), anyString(), anyString(), any())).thenThrow(new ServiceUnavailableException());

        login("alice", "secret")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("Hệ thống đang bận, vui lòng thử lại sau"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void meReturnsTheActiveUserProfile() throws Exception {
        when(authService.currentAccount(AccountRealm.USER, 7L)).thenReturn(alice());
        String token = tokens.issueForLogin(AccountRealm.USER, 7L).accessToken().value();

        mvc.perform(get("/portal/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.username").value("alice"))
                .andExpect(jsonPath("$.name").value("Alice Nguyễn"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void meIs401WhenTheUserIsNoLongerActive() throws Exception {
        when(authService.currentAccount(AccountRealm.USER, 7L)).thenThrow(new InvalidTokenException("inactive"));
        String token = tokens.issueForLogin(AccountRealm.USER, 7L).accessToken().value();

        mvc.perform(get("/portal/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }
}
