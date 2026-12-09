package com.example.usermanagement.passwordreset;

import com.example.usermanagement.passwordreset.dto.ForgotPasswordRequest;
import com.example.usermanagement.passwordreset.dto.MessageResponse;
import com.example.usermanagement.passwordreset.dto.ResetPasswordRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Design 6.2: POST /portal/forgot-password and POST /portal/reset-password (both public). */
@RestController
@RequestMapping("/portal")
public class PasswordResetController {

    static final String NEUTRAL_MESSAGE = "Nếu email đã được đăng ký, bạn sẽ nhận được hướng dẫn đặt lại mật khẩu.";

    private final PasswordResetService service;

    public PasswordResetController(PasswordResetService service) {
        this.service = service;
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<MessageResponse> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request,
            HttpServletRequest http) {
        service.requestReset(request.email(), clientIp(http));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new MessageResponse(NEUTRAL_MESSAGE));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request,
            HttpServletRequest http) {
        service.resetPassword(request.token(), request.newPassword(), clientIp(http));
        return ResponseEntity.noContent().build();
    }

    private static String clientIp(HttpServletRequest http) {
        String ip = http.getRemoteAddr();
        return ip == null || ip.isBlank() ? "unknown" : ip;
    }
}
