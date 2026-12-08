package com.example.usermanagement.web;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.admin.Admin;
import com.example.usermanagement.admin.AdminAccountDirectory;
import com.example.usermanagement.admin.AdminRepository;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.audit.AuditEventType;
import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.AdminAuthController;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.auth.UserAuthController;
import com.example.usermanagement.user.User;
import com.example.usermanagement.user.UserAccountDirectory;
import com.example.usermanagement.user.UserRepository;
import com.example.usermanagement.user.UserStatus;
import org.springframework.beans.BeanUtils;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * T038 (001) and T035 (002): lockout over HTTP for both portals, with the real AuthService and a stubbed attempt
 * store.
 */
@WebMvcTest(controllers = {AdminAuthController.class, UserAuthController.class},
        properties = "auth.jwt.secret=" + com.example.usermanagement.support.TestJwt.SECRET)
@Import({WebTestConfig.class, AuthService.class, AdminAccountDirectory.class, UserAccountDirectory.class})
class LoginLockoutTest {

    static final String LOCKED_MESSAGE = "Bạn đã đăng nhập sai quá nhiều lần. Vui lòng thử lại sau 2 phút";

    @Autowired
    MockMvc mvc;

    @Autowired
    PasswordEncoder encoder;

    @MockitoBean
    AdminRepository admins;

    @MockitoBean
    UserRepository users;

    @MockitoBean
    AuditService audit;

    @MockitoBean
    LoginAttemptService attempts;

    @BeforeEach
    void setUp() {
        Admin admin = new Admin("admin", encoder.encode("correct-pass"), true);
        ReflectionTestUtils.setField(admin, "id", 1L);
        when(admins.findByNormalizedUsername("admin")).thenReturn(Optional.of(admin));
        when(admins.findByNormalizedUsername("ghost")).thenReturn(Optional.empty());
        when(attempts.acquire(eq(AccountRealm.ADMIN), anyString())).thenReturn(Duration.ZERO);
        when(attempts.recordFailure(eq(AccountRealm.ADMIN), anyString())).thenReturn(Duration.ZERO);

        when(users.findByNormalizedUsername("alice")).thenReturn(Optional.of(user(7L, "alice", UserStatus.ACTIVE)));
        when(users.findByNormalizedUsername("pending"))
                .thenReturn(Optional.of(user(8L, "pending", UserStatus.INACTIVE)));
        when(users.findByNormalizedUsername("ghost")).thenReturn(Optional.empty());
        when(attempts.acquire(eq(AccountRealm.USER), anyString())).thenReturn(Duration.ZERO);
        when(attempts.recordFailure(eq(AccountRealm.USER), anyString())).thenReturn(Duration.ZERO);
    }

    private User user(long id, String username, UserStatus status) {
        User u = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(u, "id", id);
        ReflectionTestUtils.setField(u, "username", username);
        ReflectionTestUtils.setField(u, "password", encoder.encode("correct-pass"));
        ReflectionTestUtils.setField(u, "status", status);
        return u;
    }

    private ResultActions portalLogin(String username, String password) throws Exception {
        return mvc.perform(post("/portal/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    @Test
    void lockedAccountIsRefusedEvenWithTheCorrectPassword() throws Exception {
        when(attempts.acquire(eq(AccountRealm.ADMIN), eq("admin"))).thenReturn(Duration.ofMillis(119_200));

        login("admin", "correct-pass")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"))
                .andExpect(jsonPath("$.error").value(LOCKED_MESSAGE))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(header().doesNotExist("Set-Cookie"));

        verify(attempts, never()).recordSuccess(any(), anyString());
        verify(audit).record(eq(AccountRealm.ADMIN), eq(AuditEventType.LOCKED), eq("admin"), isNull(), isNull(), any());
    }

    @Test
    void unknownUsernameGetsTheIdenticalLockedResponse() throws Exception {
        when(attempts.acquire(eq(AccountRealm.ADMIN), eq("admin"))).thenReturn(Duration.ofMillis(119_200));
        when(attempts.acquire(eq(AccountRealm.ADMIN), eq("ghost"))).thenReturn(Duration.ofMillis(119_200));

        String known = login("admin", "x").andReturn().getResponse().getContentAsString();
        login("ghost", "x")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"))
                .andExpect(result -> org.assertj.core.api.Assertions
                        .assertThat(result.getResponse().getContentAsString()).isEqualTo(known));
    }

    @Test
    void failureThatReachesTheLimitIsStillTheGenericError() throws Exception {
        when(attempts.recordFailure(eq(AccountRealm.ADMIN), eq("admin"))).thenReturn(Duration.ofMinutes(15));

        login("admin", "wrong")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Tên đăng nhập hoặc mật khẩu không đúng"));

        verify(audit).record(eq(AccountRealm.ADMIN), eq(AuditEventType.LOGIN_FAILURE), eq("admin"), eq(1L), isNull(), any());
        verify(audit).record(eq(AccountRealm.ADMIN), eq(AuditEventType.LOCKED), eq("admin"), eq(1L), isNull(), any());
    }

    @Test
    void successResetsTheCounter() throws Exception {
        login("admin", "correct-pass").andExpect(status().isOk());

        verify(attempts).recordSuccess(eq(AccountRealm.ADMIN), eq("admin"));
    }

    @Test
    void redisDownBeforeCheckingReturns503AndNoSession() throws Exception {
        when(attempts.acquire(eq(AccountRealm.ADMIN), eq("admin"))).thenThrow(new ServiceUnavailableException());

        login("admin", "correct-pass")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value(containsString("Hệ thống")))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void redisDownWhenResettingReturns503AndNoSession() throws Exception {
        org.mockito.Mockito.doThrow(new ServiceUnavailableException()).when(attempts).recordSuccess(eq(AccountRealm.ADMIN), eq("admin"));

        login("admin", "correct-pass")
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist("Set-Cookie"));

        verify(audit, never()).record(any(), eq(AuditEventType.LOGIN_SUCCESS), any(), any(), any(), any());
    }

    // ---- 002 / T035: the user portal ----

    @Test
    void portalLockedUserIsRefusedEvenWithTheCorrectPassword() throws Exception {
        when(attempts.acquire(eq(AccountRealm.USER), eq("alice"))).thenReturn(Duration.ofMillis(119_200));

        portalLogin("alice", "correct-pass")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"))
                .andExpect(jsonPath("$.error").value(LOCKED_MESSAGE))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(header().doesNotExist("Set-Cookie"));

        verify(attempts, never()).recordSuccess(any(), anyString());
        verify(attempts, never()).acquire(eq(AccountRealm.ADMIN), anyString());
        verify(audit).record(eq(AccountRealm.USER), eq(AuditEventType.LOCKED), eq("alice"), isNull(), isNull(), any());
    }

    @Test
    void portalUnknownUsernameGetsTheIdenticalLockedResponse() throws Exception {
        when(attempts.acquire(eq(AccountRealm.USER), anyString())).thenReturn(Duration.ofMillis(119_200));

        String known = portalLogin("alice", "x").andReturn().getResponse().getContentAsString();
        portalLogin("ghost", "x")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"))
                .andExpect(result -> org.assertj.core.api.Assertions
                        .assertThat(result.getResponse().getContentAsString()).isEqualTo(known));
    }

    @Test
    void portalFailureThatReachesTheLimitIsStillTheGenericError() throws Exception {
        when(attempts.recordFailure(eq(AccountRealm.USER), eq("alice"))).thenReturn(Duration.ofMinutes(15));

        portalLogin("alice", "wrong")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Tên đăng nhập hoặc mật khẩu không đúng"));

        verify(audit).record(eq(AccountRealm.USER), eq(AuditEventType.LOGIN_FAILURE), eq("alice"), eq(7L), isNull(), any());
        verify(audit).record(eq(AccountRealm.USER), eq(AuditEventType.LOCKED), eq("alice"), eq(7L), isNull(), any());
    }

    @Test
    void portalSuccessResetsTheCounter() throws Exception {
        portalLogin("alice", "correct-pass").andExpect(status().isOk());

        verify(attempts).recordSuccess(eq(AccountRealm.USER), eq("alice"));
        verify(attempts, never()).recordSuccess(eq(AccountRealm.ADMIN), anyString());
    }

    @Test
    void portalInactiveUserWithTheCorrectPasswordResetsTheCounter() throws Exception {
        portalLogin("pending", "correct-pass").andExpect(status().isForbidden());

        verify(attempts).recordSuccess(eq(AccountRealm.USER), eq("pending"));
        verify(attempts, never()).recordFailure(any(), anyString());
    }

    @Test
    void portalLockIsCheckedBeforeInactivity() throws Exception {
        when(attempts.acquire(eq(AccountRealm.USER), eq("pending"))).thenReturn(Duration.ofMinutes(10));

        portalLogin("pending", "correct-pass")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value(LOCKED_MESSAGE.replace("2 phút", "10 phút")));

        verify(audit, never()).record(any(), eq(AuditEventType.LOGIN_INACTIVE), any(), any(), any(), any());
    }

    @Test
    void portalRedisDownReturns503AndNoSession() throws Exception {
        when(attempts.acquire(eq(AccountRealm.USER), eq("alice"))).thenThrow(new ServiceUnavailableException());

        portalLogin("alice", "correct-pass")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value(containsString("Hệ thống")))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }
}
