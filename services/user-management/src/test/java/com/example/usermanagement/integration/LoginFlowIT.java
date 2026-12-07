package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** T024: dev bootstrap admin -> POST /admin/login -> GET /admin/me, on Testcontainers only. */
@Testcontainers
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "auth.bootstrap.username=itadmin",
        "auth.bootstrap.password=It-Pass-123"})
class LoginFlowIT {

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void bootstrappedAdminCanSignInAndReadProfile() throws Exception {
        String body = mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\" ITADMIN \",\"password\":\"It-Pass-123\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.accessToken");

        mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("itadmin"))
                .andExpect(jsonPath("$.role").value("ADMIN"));

        assertThat(jdbc.queryForList("SELECT event_type FROM auth_audit_events", String.class))
                .contains("LOGIN_SUCCESS");
    }

    @Test
    void wrongPasswordIsRejectedAndAudited() throws Exception {
        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"itadmin\",\"password\":\"nope\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Tên đăng nhập hoặc mật khẩu không đúng"));

        assertThat(jdbc.queryForList("SELECT event_type FROM auth_audit_events", String.class))
                .contains("LOGIN_FAILURE");
    }

    @Test
    void fiveFailuresLockAnUnknownUsernameWithRetryAfter() throws Exception {
        String body = "{\"username\":\"nobody-here\",\"password\":\"guess\"}";
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized());
        }

        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error").isString());

        assertThat(jdbc.queryForList("SELECT event_type FROM auth_audit_events WHERE username = 'nobody-here'",
                String.class)).contains("LOCKED");
    }
}
