package com.facetrack.session;

import java.time.Instant;

import jakarta.persistence.*;

@Entity
@Table(name = "attendance_sessions")
public class AttendanceSession {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "class_section_id", nullable = false)
    private Long classSectionId;

    /** The faculty member who created the session. */
    @Column(name = "faculty_id", nullable = false)
    private Long facultyId;

    private String title;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SessionStatus status = SessionStatus.OPEN;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected AttendanceSession() {}

    public AttendanceSession(Long classSectionId, Long facultyId, String title, Instant startsAt, Instant endsAt, Instant createdAt) {
        this.classSectionId = classSectionId;
        this.facultyId = facultyId;
        this.title = title;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.createdAt = createdAt;
    }

    /** Attendance is accepted only while OPEN and inside [startsAt, endsAt). */
    public boolean acceptsAttendanceAt(Instant now) {
        return status == SessionStatus.OPEN && !now.isBefore(startsAt) && now.isBefore(endsAt);
    }

    public void close(Instant now) {
        this.status = SessionStatus.CLOSED;
        this.closedAt = now;
    }

    /** When it stopped accepting attendance: closed by hand, or its planned end. */
    public Instant finishedAt() { return closedAt != null && closedAt.isBefore(endsAt) ? closedAt : endsAt; }

    public Long getId() { return id; }
    public Long getClassSectionId() { return classSectionId; }
    public Long getFacultyId() { return facultyId; }
    public String getTitle() { return title; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public SessionStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getClosedAt() { return closedAt; }
}
