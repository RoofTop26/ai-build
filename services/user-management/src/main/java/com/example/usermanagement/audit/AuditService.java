package com.example.usermanagement.audit;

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

    public void record(AuditEventType type, String username, Long adminId, String sessionId, String ip) {
        repository.save(new AuditEvent(type, truncate(username, 255), adminId, sessionId, truncate(ip, 45),
                clock.instant()));
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
