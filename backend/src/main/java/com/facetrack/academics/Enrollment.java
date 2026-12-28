package com.facetrack.academics;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.BatchSize;

import jakarta.persistence.*;

@Entity
@Table(name = "enrollments")
public class Enrollment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    @Column(name = "class_section_id", nullable = false)
    private Long classSectionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EnrollmentStatus status = EnrollmentStatus.ACTIVE;

    @ElementCollection
    @CollectionTable(name = "enrollment_periods", joinColumns = @JoinColumn(name = "enrollment_id"))
    @BatchSize(size = 200) // reports read the periods of a whole class
    private List<EnrollmentPeriod> periods = new ArrayList<>();

    protected Enrollment() {}

    public Enrollment(Long studentId, Long classSectionId, Instant joinedAt) {
        this.studentId = studentId;
        this.classSectionId = classSectionId;
        periods.add(new EnrollmentPeriod(joinedAt, null));
    }

    public Long getId() { return id; }
    public Long getStudentId() { return studentId; }
    public Long getClassSectionId() { return classSectionId; }
    /** Whether the student was in the class at the given moment, such as the end of a session. */
    public boolean memberAt(Instant moment) { return periods.stream().anyMatch(p -> p.covers(moment)); }
    public EnrollmentStatus getStatus() { return status; }

    public void changeStatus(EnrollmentStatus newStatus, Instant now) {
        if (newStatus == status) return;
        status = newStatus;
        if (newStatus == EnrollmentStatus.ACTIVE) periods.add(new EnrollmentPeriod(now, null));
        else periods.replaceAll(p -> p.leftAt() == null ? new EnrollmentPeriod(p.joinedAt(), now) : p);
    }
}
