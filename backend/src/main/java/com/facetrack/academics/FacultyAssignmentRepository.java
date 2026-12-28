package com.facetrack.academics;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FacultyAssignmentRepository extends JpaRepository<FacultyAssignment, Long> {
    boolean existsByFacultyIdAndClassSectionId(Long facultyId, Long classSectionId);
    List<FacultyAssignment> findByClassSectionId(Long classSectionId);
}
