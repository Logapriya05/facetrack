package com.facetrack.attendance;

import java.time.Instant;

import jakarta.persistence.*;

@Entity
@Table(name = "attendance_corrections")
public class AttendanceCorrection {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "attendance_record_id", nullable = false)
    private Long attendanceRecordId;

    @Column(name = "actor_id", nullable = false)
    private Long actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", nullable = false)
    private AttendanceStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false)
    private AttendanceStatus newStatus;

    @Column(nullable = false)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AttendanceCorrection() {}

    public AttendanceCorrection(Long attendanceRecordId, Long actorId, AttendanceStatus previousStatus,
                                AttendanceStatus newStatus, String reason, Instant createdAt) {
        this.attendanceRecordId = attendanceRecordId;
        this.actorId = actorId;
        this.previousStatus = previousStatus;
        this.newStatus = newStatus;
        this.reason = reason;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getAttendanceRecordId() { return attendanceRecordId; }
    public AttendanceStatus getNewStatus() { return newStatus; }
}
