package com.example.usermanagement.audit;

import com.example.usermanagement.auth.AccountRealm;
import java.time.Clock;
import org.springframework.stereotype.Service;

/** Writes security audit events. Callers pass identifiers only, never passwords or tokens. */
@Service
public class AuditService {

    private final AuditEventRepository repository;
    private final Clock clock;

    public AuditService(AuditEventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** {@code accountId} is the id within {@code realm}; user and admin events stay distinguishable (FR-017). */
    public void record(AccountRealm realm, AuditEventType type, String username, Long accountId, String sessionId,
            String ip) {
        repository.save(new AuditEvent(realm, type, truncate(username, 255), accountId, sessionId, truncate(ip, 45),
                clock.instant()));
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
