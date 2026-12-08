package com.example.usermanagement.auth;

import com.example.usermanagement.auth.TokenService.AccessClaims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bearer access token -> Authentication. Invalid tokens and tokens of a revoked session leave the request
 * anonymous so the security entry point answers 401. Only tokens with typ=access are accepted
 * (TokenService.parseAccess). If the revocation store is unreachable the request fails closed with 503.
 * Not a @Component: it is registered once, inside the SecurityFilterChain.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";

    private final TokenService tokens;
    private final SessionRevocationService revocations;

    public JwtAuthenticationFilter(TokenService tokens, SessionRevocationService revocations) {
        this.tokens = tokens;
        this.revocations = revocations;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER)) {
            try {
                AccessClaims claims = tokens.parseAccess(header.substring(BEARER.length()).trim());
                if (revocations.isSessionRevoked(claims.sessionId())
                        || revocations.isRevokedByCutoff(AccountRealm.fromRole(claims.role()), claims.accountId(),
                                claims.issuedAt())) {
                    throw new InvalidTokenException("session revoked");
                }
                var auth = new UsernamePasswordAuthenticationToken(
                        new AccountPrincipal(claims.accountId(), claims.role(), claims.sessionId()), null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + claims.role())));
                SecurityContextHolder.getContext().setAuthentication(auth);
            } catch (InvalidTokenException e) {
                SecurityContextHolder.clearContext();
            } catch (ServiceUnavailableException e) {
                SecurityContextHolder.clearContext();
                response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.getWriter().write("{\"error\":\"" + ServiceUnavailableException.MESSAGE + "\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
