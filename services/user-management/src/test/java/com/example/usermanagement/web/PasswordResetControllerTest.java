package com.example.usermanagement.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.passwordreset.InvalidResetTokenException;
import com.example.usermanagement.passwordreset.PasswordResetController;
import com.example.usermanagement.passwordreset.PasswordResetService;
import com.example.usermanagement.passwordreset.TooManyRequestsException;
import com.example.usermanagement.support.TestJwt;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Design 6.2: POST /portal/forgot-password and /portal/reset-password. */
@WebMvcTest(controllers = PasswordResetController.class, properties = "auth.jwt.secret=" + TestJwt.SECRET)
@Import(WebTestConfig.class)
class PasswordResetControllerTest {

    private static final String NEUTRAL =
            "{\"message\":\"Nếu email đã được đăng ký, bạn sẽ nhận được hướng dẫn đặt lại mật khẩu.\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    PasswordResetService service;

    private ResultActions forgot(String json) throws Exception {
        return mvc.perform(post("/portal/forgot-password").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions reset(String token, String password) throws Exception {
        return mvc.perform(post("/portal/reset-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + password + "\"}"));
    }

    @Test
    void anyWellFormedEmailGets202WithTheIdenticalNeutralBody() throws Exception {
        String known = forgot("{\"email\":\"alice@example.com\"}").andExpect(status().isAccepted())
                .andExpect(content().json(NEUTRAL, true)).andReturn().getResponse().getContentAsString();
        // Unknown and cooling-down emails are silent in the service, so the controller sees the same outcome.
        String unknown = forgot("{\"email\":\"ghost@example.com\"}").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(unknown).isEqualTo(known);
        verify(service).requestReset(eq("alice@example.com"), anyString());
    }

    @Test
    void emailIsTrimmedBeforeItReachesTheService() throws Exception {
        forgot("{\"email\":\"  alice@example.com \"}").andExpect(status().isAccepted());
        verify(service).requestReset(eq("alice@example.com"), anyString());
    }

    @Test
    void malformedEmailReturns400WithoutCallingTheService() throws Exception {
        forgot("{\"email\":\"not-an-email\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Dữ liệu không hợp lệ"));
        forgot("{\"email\":\"\"}").andExpect(status().isBadRequest());
        forgot("{}").andExpect(status().isBadRequest());
        forgot("{\"email\":\"" + "a".repeat(250) + "@example.com\"}").andExpect(status().isBadRequest());
        verify(service, never()).requestReset(any(), any());
    }

    @Test
    void ipLimitReturns429WithRetryAfterRoundedUpToWholeSeconds() throws Exception {
        doThrow(new TooManyRequestsException(Duration.ofMillis(1500))).when(service).requestReset(any(), anyString());

        forgot("{\"email\":\"alice@example.com\"}").andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(jsonPath("$.error").value("Bạn đã gửi quá nhiều yêu cầu. Vui lòng thử lại sau."));
    }

    @Test
    void retryAfterIsAtLeastOneSecond() throws Exception {
        doThrow(new TooManyRequestsException(Duration.ofMillis(10))).when(service).requestReset(any(), anyString());

        forgot("{\"email\":\"alice@example.com\"}").andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"));
    }

    @Test
    void redisDownReturns503() throws Exception {
        doThrow(new ServiceUnavailableException()).when(service).requestReset(any(), anyString());

        forgot("{\"email\":\"alice@example.com\"}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("Hệ thống đang bận, vui lòng thử lại sau"));
    }

    @Test
    void successfulResetReturns204WithNoBody() throws Exception {
        reset("a.token.value", "New-Pass-1").andExpect(status().isNoContent()).andExpect(content().string(""));
        verify(service).resetPassword(eq("a.token.value"), eq("New-Pass-1"), anyString());
    }

    @Test
    void anyTokenProblemReturns400WithTheInvalidLinkMessage() throws Exception {
        doThrow(new InvalidResetTokenException()).when(service).resetPassword(any(), any(), anyString());

        reset("bad", "New-Pass-1").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn"));
    }

    @Test
    void shortAndOverlongPasswordsReturn400() throws Exception {
        reset("a.token.value", "12345").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Dữ liệu không hợp lệ"));
        // 73 bytes: 24 three-byte characters plus one ASCII character
        reset("a.token.value", "ậ".repeat(24) + "a").andExpect(status().isBadRequest());
        // 73 bytes: 36 two-byte characters plus one ASCII character
        reset("a.token.value", "é".repeat(36) + "a").andExpect(status().isBadRequest());
        reset("a.token.value", "é".repeat(36)).andExpect(status().isNoContent());
        verify(service, never()).resetPassword(any(), eq("12345"), any());
    }

    @Test
    void blankTokenOrMissingPasswordReturn400() throws Exception {
        reset(" ", "New-Pass-1").andExpect(status().isBadRequest());
        mvc.perform(post("/portal/reset-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"t\"}")).andExpect(status().isBadRequest());
    }
}
