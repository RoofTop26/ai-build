package com.example.usermanagement.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** MockMvc helpers for the admin auth endpoints in integration tests. */
public final class AuthFlow {

    public static final String COOKIE = "admin_refresh";

    private final MockMvc mvc;

    public AuthFlow(MockMvc mvc) {
        this.mvc = mvc;
    }

    /** A signed-in session: access token plus refresh cookie value. */
    public record Session(String accessToken, String refreshToken) {
    }

    public Session login(String username, String password) throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn().getResponse();
        if (response.getStatus() != 200) {
            throw new AssertionError("login failed with " + response.getStatus());
        }
        return session(response);
    }

    public ResultActions refresh(String refreshToken) throws Exception {
        return mvc.perform(post("/admin/refresh").header("X-Requested-With", "admin-portal")
                .cookie(new Cookie(COOKIE, refreshToken)));
    }

    public ResultActions me(String accessToken) throws Exception {
        return mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
    }

    public ResultActions logout(String accessToken, String refreshToken) throws Exception {
        var request = post("/admin/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        if (refreshToken != null) {
            request.cookie(new Cookie(COOKIE, refreshToken));
        }
        return mvc.perform(request);
    }

    /** Reads the access token and the refresh cookie from a successful login or refresh response. */
    public static Session session(MockHttpServletResponse response) throws Exception {
        Cookie cookie = response.getCookie(COOKIE);
        if (cookie == null) {
            throw new AssertionError("no refresh cookie in response");
        }
        return new Session(JsonPath.read(response.getContentAsString(), "$.accessToken"), cookie.getValue());
    }
}
