package com.example.usermanagement.support;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/** Hand-built tokens for negative security tests. */
public final class TestJwt {

    public static final String SECRET = "web-test-secret-that-is-longer-than-32-bytes";

    private TestJwt() {
    }

    public static String access(String role, Instant exp) {
        var b = Jwts.builder()
                .subject("1")
                .id(UUID.randomUUID().toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("typ", "access")
                .issuedAt(Date.from(exp.minusSeconds(900)))
                .expiration(Date.from(exp));
        if (role != null) {
            b.claim("role", role);
        }
        return b.signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256).compact();
    }
}
