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
 * Access: sub, role, sid, jti, typ=access. Refresh: sub, role, sid, jti, typ=refresh; its expiry is fixed at
 * login and kept across rotations (absolute session cap). {@code sub} is the account id within the realm named by
 * {@code role} (002 research U2), so a token of one portal is never accepted by the other.
 */
@Service
public class TokenService {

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

    /** Starts a new session for an account of the given realm. */
    public TokenPair issueForLogin(AccountRealm realm, long accountId) {
        Instant now = clock.instant();
        return issue(realm, accountId, UUID.randomUUID().toString(), now, now.plus(refreshTtl));
    }

    /** New pair for the same session and realm; refresh expiry stays the original absolute cap. */
    public TokenPair rotate(RefreshClaims current) {
        return issue(current.realm(), current.accountId(), current.sessionId(), clock.instant(), current.expiresAt());
    }

    private TokenPair issue(AccountRealm realm, long accountId, String sessionId, Instant now, Instant sessionEnd) {
        Instant accessExp = min(now.plus(accessTtl), sessionEnd);
        IssuedToken access = sign(realm, accountId, sessionId, ACCESS, now, accessExp);
        IssuedToken refresh = sign(realm, accountId, sessionId, REFRESH, now, sessionEnd);
        return new TokenPair(access, refresh, sessionId);
    }

    private IssuedToken sign(AccountRealm realm, long accountId, String sessionId, String typ, Instant now,
            Instant exp) {
        String jti = UUID.randomUUID().toString();
        String token = Jwts.builder()
                .subject(Long.toString(accountId))
                .id(jti)
                .claim(ROLE, realm.role())
                .claim(SID, sessionId)
                .claim(TYP, typ)
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        return new IssuedToken(token, jti, exp);
    }

    public AccessClaims parseAccess(String token) {
        Claims c = parse(token, ACCESS);
        String role = c.get(ROLE, String.class);
        if (role == null) {
            throw new InvalidTokenException("missing role");
        }
        return new AccessClaims(accountId(c), role, required(c.get(SID, String.class)), required(c.getId()),
                c.getExpiration().toInstant());
    }

    /** Rejects refresh tokens without a known {@code role} (e.g. issued by 001 before the claim existed). */
    public RefreshClaims parseRefresh(String token) {
        Claims c = parse(token, REFRESH);
        AccountRealm realm = AccountRealm.fromRole(c.get(ROLE, String.class));
        return new RefreshClaims(accountId(c), realm, required(c.get(SID, String.class)), required(c.getId()),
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

    private static long accountId(Claims c) {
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

    public record AccessClaims(long accountId, String role, String sessionId, String tokenId, Instant expiresAt) {
    }

    public record RefreshClaims(long accountId, AccountRealm realm, String sessionId, String tokenId,
            Instant expiresAt) {
    }
}
