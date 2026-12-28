package com.facetrack.audit;

import java.time.Instant;

import jakarta.persistence.*;

@Entity
@Table(name = "audit_events")
public class AuditEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "actor_id")
    private Long actorId;

    @Column(nullable = false)
    private String action;

    @Column(name = "entity_type", nullable = false)
    private String entityType;

    @Column(name = "entity_id")
    private Long entityId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    private String metadata;

    protected AuditEvent() {}

    public AuditEvent(Long actorId, String action, String entityType, Long entityId, Instant createdAt, String metadata) {
        this.actorId = actorId;
        this.action = action;
        this.entityType = entityType;
        this.entityId = entityId;
        this.createdAt = createdAt;
        this.metadata = metadata;
    }

    public Long getId() { return id; }
    public Long getActorId() { return actorId; }
    public String getAction() { return action; }
    public String getEntityType() { return entityType; }
    public Long getEntityId() { return entityId; }
    public Instant getCreatedAt() { return createdAt; }
    public String getMetadata() { return metadata; }
}
