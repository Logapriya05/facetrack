package com.facetrack.people;

import com.facetrack.common.RecordStatus;

import jakarta.persistence.*;

@Entity
@Table(name = "students")
public class Student {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, unique = true)
    private Long userId;

    /** Matches the student ID used in the recognition dataset folder names. */
    @Column(name = "student_code", nullable = false, unique = true)
    private String studentCode;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RecordStatus status = RecordStatus.ACTIVE;

    protected Student() {}

    public Student(Long userId, String studentCode, String displayName) {
        this.userId = userId;
        this.studentCode = studentCode;
        this.displayName = displayName;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getStudentCode() { return studentCode; }
    public String getDisplayName() { return displayName; }
    public RecordStatus getStatus() { return status; }
    public void setStatus(RecordStatus status) { this.status = status; }
    public boolean isActive() { return status == RecordStatus.ACTIVE; }
}
