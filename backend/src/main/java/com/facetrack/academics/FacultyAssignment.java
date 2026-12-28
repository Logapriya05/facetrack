package com.facetrack.academics;

import jakarta.persistence.*;

@Entity
@Table(name = "faculty_assignments")
public class FacultyAssignment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "faculty_id", nullable = false)
    private Long facultyId;

    @Column(name = "class_section_id", nullable = false)
    private Long classSectionId;

    protected FacultyAssignment() {}

    public FacultyAssignment(Long facultyId, Long classSectionId) {
        this.facultyId = facultyId;
        this.classSectionId = classSectionId;
    }

    public Long getId() { return id; }
    public Long getFacultyId() { return facultyId; }
    public Long getClassSectionId() { return classSectionId; }
}
