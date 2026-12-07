package com.example.usermanagement.error;

/** The only error body shape returned to clients: {@code {"error": "..."}}. */
public record ErrorResponse(String error) {
}
