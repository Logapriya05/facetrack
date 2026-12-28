package com.facetrack.academics;

import jakarta.persistence.*;

@Entity
@Table(name = "class_sections")
public class ClassSection {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "course_id")
    private Course course;

    @Column(name = "section_name", nullable = false)
    private String sectionName;

    @Column(name = "academic_term", nullable = false)
    private String academicTerm;

    protected ClassSection() {}

    public ClassSection(Course course, String sectionName, String academicTerm) {
        this.course = course;
        this.sectionName = sectionName;
        this.academicTerm = academicTerm;
    }

    public Long getId() { return id; }
    public Course getCourse() { return course; }
    public String getSectionName() { return sectionName; }
    public String getAcademicTerm() { return academicTerm; }

    public String label() {
        return course.getCode() + " " + sectionName + " (" + academicTerm + ")";
    }
}
