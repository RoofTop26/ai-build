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

/** MockMvc helpers for the auth endpoints of one portal (admin by default) in integration tests. */
public final class AuthFlow {

    public static final String COOKIE = "admin_refresh";

    private final MockMvc mvc;
    private final String base;
    private final String cookieName;
    private final String requestedWith;

    public AuthFlow(MockMvc mvc) {
        this(mvc, "/admin", COOKIE, "admin-portal");
    }

    private AuthFlow(MockMvc mvc, String base, String cookieName, String requestedWith) {
        this.mvc = mvc;
        this.base = base;
        this.cookieName = cookieName;
        this.requestedWith = requestedWith;
    }

    /** Helpers for the user portal: /portal/*, cookie user_refresh, header user-portal (002). */
    public static AuthFlow user(MockMvc mvc) {
        return new AuthFlow(mvc, "/portal", "user_refresh", "user-portal");
    }

    public String cookieName() {
        return cookieName;
    }

    /** A signed-in session: access token plus refresh cookie value. */
    public record Session(String accessToken, String refreshToken) {
    }

    public Session login(String username, String password) throws Exception {
        MockHttpServletResponse response = mvc.perform(post(base + "/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn().getResponse();
        if (response.getStatus() != 200) {
            throw new AssertionError("login failed with " + response.getStatus());
        }
        return sessionOf(response);
    }

    public ResultActions refresh(String refreshToken) throws Exception {
        return mvc.perform(post(base + "/refresh").header("X-Requested-With", requestedWith)
                .cookie(new Cookie(cookieName, refreshToken)));
    }

    public ResultActions me(String accessToken) throws Exception {
        return mvc.perform(get(base + "/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
    }

    public ResultActions logout(String accessToken, String refreshToken) throws Exception {
        var request = post(base + "/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        if (refreshToken != null) {
            request.cookie(new Cookie(cookieName, refreshToken));
        }
        return mvc.perform(request);
    }

    /** Reads the access token and this portal's refresh cookie from a successful login or refresh response. */
    public Session sessionOf(MockHttpServletResponse response) throws Exception {
        return read(response, cookieName);
    }

    /** Reads the access token and the admin refresh cookie from a successful login or refresh response. */
    public static Session session(MockHttpServletResponse response) throws Exception {
        return read(response, COOKIE);
    }

    private static Session read(MockHttpServletResponse response, String cookieName) throws Exception {
        Cookie cookie = response.getCookie(cookieName);
        if (cookie == null) {
            throw new AssertionError("no refresh cookie in response");
        }
        return new Session(JsonPath.read(response.getContentAsString(), "$.accessToken"), cookie.getValue());
    }
}
