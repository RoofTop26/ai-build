package com.example.usermanagement.auth;

import com.example.usermanagement.config.AuthProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Issues and verifies JWTs (research R1, data-model.md "Token claims").
 * Access: sub, role, sid, jti, typ=access. Refresh: sub, sid, jti, typ=refresh; its expiry is fixed at
 * login and kept across rotations (absolute session cap).
 */
@Service
public class TokenService {

    public static final String ROLE_ADMIN = "ADMIN";
    static final int MIN_SECRET_BYTES = 32;
    private static final String TYP = "typ";
    private static final String ROLE = "role";
    private static final String SID = "sid";
    private static final String ACCESS = "access";
    private static final String REFRESH = "refresh";

    private final SecretKey key;
    private final Duration accessTtl;
    private final Duration refreshTtl;
    private final Clock clock;

    public TokenService(AuthProperties.Jwt jwt, Clock clock) {
        String secret = jwt.secret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("JWT_SECRET must be at least " + MIN_SECRET_BYTES + " bytes");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTtl = jwt.accessTokenTtl();
        this.refreshTtl = jwt.refreshTokenTtl();
        this.clock = clock;
    }

    /** Starts a new session for the admin. */
    public TokenPair issueForLogin(long adminId) {
        Instant now = clock.instant();
        return issue(adminId, UUID.randomUUID().toString(), now, now.plus(refreshTtl));
    }

    /** New pair for the same session; refresh expiry stays the original absolute cap. */
    public TokenPair rotate(RefreshClaims current) {
        return issue(current.adminId(), current.sessionId(), clock.instant(), current.expiresAt());
    }

    private TokenPair issue(long adminId, String sessionId, Instant now, Instant sessionEnd) {
        Instant accessExp = min(now.plus(accessTtl), sessionEnd);
        IssuedToken access = sign(adminId, sessionId, ACCESS, now, accessExp);
        IssuedToken refresh = sign(adminId, sessionId, REFRESH, now, sessionEnd);
        return new TokenPair(access, refresh, sessionId);
    }

    private IssuedToken sign(long adminId, String sessionId, String typ, Instant now, Instant exp) {
        String jti = UUID.randomUUID().toString();
        var builder = Jwts.builder()
                .subject(Long.toString(adminId))
                .id(jti)
                .claim(SID, sessionId)
                .claim(TYP, typ)
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp));
        if (ACCESS.equals(typ)) {
            builder.claim(ROLE, ROLE_ADMIN);
        }
        return new IssuedToken(builder.signWith(key, Jwts.SIG.HS256).compact(), jti, exp);
    }

    public AccessClaims parseAccess(String token) {
        Claims c = parse(token, ACCESS);
        String role = c.get(ROLE, String.class);
        if (role == null) {
            throw new InvalidTokenException("missing role");
        }
        return new AccessClaims(adminId(c), role, required(c.get(SID, String.class)), required(c.getId()),
                c.getExpiration().toInstant());
    }

    public RefreshClaims parseRefresh(String token) {
        Claims c = parse(token, REFRESH);
        return new RefreshClaims(adminId(c), required(c.get(SID, String.class)), required(c.getId()),
                c.getExpiration().toInstant());
    }

    private Claims parse(String token, String expectedTyp) {
        if (token == null || token.isBlank()) {
            throw new InvalidTokenException("missing token");
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            if (!expectedTyp.equals(claims.get(TYP, String.class))) {
                throw new InvalidTokenException("wrong token type");
            }
            if (claims.getExpiration() == null) {
                throw new InvalidTokenException("missing expiry");
            }
            return claims;
        } catch (JwtException | IllegalArgumentException e) {
            throw new InvalidTokenException("invalid token", e);
        }
    }

    private static long adminId(Claims c) {
        try {
            return Long.parseLong(required(c.getSubject()));
        } catch (NumberFormatException e) {
            throw new InvalidTokenException("invalid subject", e);
        }
    }

    private static String required(String value) {
        if (value == null || value.isBlank()) {
            throw new InvalidTokenException("missing claim");
        }
        return value;
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    public record IssuedToken(String value, String tokenId, Instant expiresAt) {
        @Override
        public String toString() {
            return "IssuedToken[tokenId=" + tokenId + ", expiresAt=" + expiresAt + "]";
        }
    }

    public record TokenPair(IssuedToken accessToken, IssuedToken refreshToken, String sessionId) {
    }

    public record AccessClaims(long adminId, String role, String sessionId, String tokenId, Instant expiresAt) {
    }

    public record RefreshClaims(long adminId, String sessionId, String tokenId, Instant expiresAt) {
    }
}
