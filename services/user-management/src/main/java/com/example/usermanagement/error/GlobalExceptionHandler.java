package com.example.usermanagement.error;

import com.example.usermanagement.auth.AccountInactiveException;
import com.example.usermanagement.auth.AccountLockedException;
import com.example.usermanagement.auth.InvalidCredentialsException;
import com.example.usermanagement.auth.InvalidTokenException;
import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.passwordreset.InvalidResetTokenException;
import com.example.usermanagement.passwordreset.TooManyRequestsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Maps exceptions to {@link ErrorResponse}; messages are Vietnamese and never expose internals. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    static final String INVALID_REQUEST = "Dữ liệu không hợp lệ";
    static final String NOT_FOUND = "Không tìm thấy";
    static final String METHOD_NOT_ALLOWED = "Phương thức không được hỗ trợ";
    static final String UNSUPPORTED_MEDIA = "Định dạng dữ liệu không được hỗ trợ";
    static final String UNAUTHENTICATED = "Bạn chưa đăng nhập hoặc phiên đăng nhập đã hết hạn";
    static final String INVALID_RESET_LINK = "Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn";
    static final String INTERNAL = "Lỗi hệ thống, vui lòng thử lại sau";

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ErrorResponse> badRequest(Exception e) {
        return body(HttpStatus.BAD_REQUEST, INVALID_REQUEST);
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    ResponseEntity<ErrorResponse> invalidCredentials(InvalidCredentialsException e) {
        return body(HttpStatus.UNAUTHORIZED, InvalidCredentialsException.MESSAGE);
    }

    /** 002 research U3: only raised after a correct password, so the status is not disclosed to guessers. */
    @ExceptionHandler(AccountInactiveException.class)
    ResponseEntity<ErrorResponse> inactive(AccountInactiveException e) {
        return body(HttpStatus.FORBIDDEN, AccountInactiveException.MESSAGE);
    }

    @ExceptionHandler(AccountLockedException.class)
    ResponseEntity<ErrorResponse> locked(AccountLockedException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()))
                .body(new ErrorResponse(e.getMessage()));
    }

    @ExceptionHandler(ServiceUnavailableException.class)
    ResponseEntity<ErrorResponse> unavailable(ServiceUnavailableException e) {
        log.warn("Auth dependency unavailable, failing closed");
        return body(HttpStatus.SERVICE_UNAVAILABLE, ServiceUnavailableException.MESSAGE);
    }

    @ExceptionHandler(InvalidResetTokenException.class)
    ResponseEntity<ErrorResponse> invalidResetLink(InvalidResetTokenException e) {
        return body(HttpStatus.BAD_REQUEST, INVALID_RESET_LINK);
    }

    /** Per-IP forgot-password limit; Retry-After is whole seconds, rounded up, at least 1. */
    @ExceptionHandler(TooManyRequestsException.class)
    ResponseEntity<ErrorResponse> tooManyRequests(TooManyRequestsException e) {
        long seconds = Math.max(1, Math.ceilDiv(e.retryAfter().toMillis(), 1000L));
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(seconds))
                .body(new ErrorResponse(e.getMessage()));
    }

    @ExceptionHandler(InvalidTokenException.class)
    ResponseEntity<ErrorResponse> invalidToken(InvalidTokenException e) {
        return body(HttpStatus.UNAUTHORIZED, UNAUTHENTICATED);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorResponse> notFound(NoResourceFoundException e) {
        return body(HttpStatus.NOT_FOUND, NOT_FOUND);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> methodNotAllowed(HttpRequestMethodNotSupportedException e) {
        return body(HttpStatus.METHOD_NOT_ALLOWED, METHOD_NOT_ALLOWED);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorResponse> unsupportedMedia(HttpMediaTypeNotSupportedException e) {
        return body(HttpStatus.UNSUPPORTED_MEDIA_TYPE, UNSUPPORTED_MEDIA);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> unexpected(Exception e) {
        // Log the type only; exception messages may carry sensitive data.
        log.error("Unhandled exception: {}", e.getClass().getName());
        return body(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL);
    }

    private static ResponseEntity<ErrorResponse> body(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ErrorResponse(message));
    }
}
