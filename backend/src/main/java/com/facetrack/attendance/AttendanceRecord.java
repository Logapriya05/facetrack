package com.facetrack.attendance;

import java.time.Instant;

import jakarta.persistence.*;

@Entity
@Table(name = "attendance_records")
public class AttendanceRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AttendanceStatus status;

    @Column(name = "marked_at", nullable = false)
    private Instant markedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AttendanceMethod method;

    @Column(name = "recognition_result_id")
    private Long recognitionResultId;

    @Column(name = "marked_by", nullable = false)
    private Long markedBy;

    protected AttendanceRecord() {}

    public Long getId() { return id; }
    public Long getSessionId() { return sessionId; }
    public Long getStudentId() { return studentId; }
    public AttendanceStatus getStatus() { return status; }
    public void setStatus(AttendanceStatus status) { this.status = status; }
    public Instant getMarkedAt() { return markedAt; }
    public AttendanceMethod getMethod() { return method; }
    public Long getRecognitionResultId() { return recognitionResultId; }
    public Long getMarkedBy() { return markedBy; }
}
