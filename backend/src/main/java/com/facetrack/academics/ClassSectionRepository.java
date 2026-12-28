package com.facetrack.academics;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ClassSectionRepository extends JpaRepository<ClassSection, Long> {
    @EntityGraph(attributePaths = "course")
    @Query("select s from ClassSection s order by s.academicTerm desc, s.id")
    List<ClassSection> findAllWithCourse();

    @EntityGraph(attributePaths = "course")
    @Query("select s from ClassSection s where s.id in (select a.classSectionId from FacultyAssignment a where a.facultyId = :facultyId) order by s.id")
    List<ClassSection> findAssignedTo(Long facultyId);

    @EntityGraph(attributePaths = "course")
    @Query("select s from ClassSection s where s.id in (select e.classSectionId from Enrollment e where e.studentId = :studentId and e.status = com.facetrack.academics.EnrollmentStatus.ACTIVE) order by s.id")
    List<ClassSection> findActiveEnrollmentsOf(Long studentId);

    /** Also classes the student has left. */
    @EntityGraph(attributePaths = "course")
    @Query("select s from ClassSection s where s.id in (select e.classSectionId from Enrollment e where e.studentId = :studentId) order by s.id")
    List<ClassSection> findAllEnrollmentsOf(Long studentId);
}
