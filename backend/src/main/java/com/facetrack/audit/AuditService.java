package com.facetrack.audit;

import java.time.Clock;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Append-only audit trail. Joins the caller's transaction so an audit row is written
 * if and only if the audited change commits. Metadata must never hold images or templates.
 */
@Service
public class AuditService {
    private final AuditEventRepository repo;
    private final ObjectMapper mapper;
    private final Clock clock;

    public AuditService(AuditEventRepository repo, ObjectMapper mapper, Clock clock) {
        this.repo = repo;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Long actorId, String action, String entityType, Long entityId, Map<String, ?> metadata) {
        repo.save(new AuditEvent(actorId, action, entityType, entityId, clock.instant(), toJson(metadata)));
    }

    private String toJson(Map<String, ?> metadata) {
        if (metadata == null || metadata.isEmpty()) return null;
        try {
            return mapper.writeValueAsString(metadata);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Unserializable audit metadata", e);
        }
    }
}
