package com.facetrack.academics;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EnrollmentRepository extends JpaRepository<Enrollment, Long> {
    boolean existsByStudentIdAndClassSectionIdAndStatus(Long studentId, Long classSectionId, EnrollmentStatus status);
    Optional<Enrollment> findByStudentIdAndClassSectionId(Long studentId, Long classSectionId);
    List<Enrollment> findByClassSectionIdOrderById(Long classSectionId);
    List<Enrollment> findByStudentId(Long studentId);
    long countByClassSectionIdAndStatus(Long classSectionId, EnrollmentStatus status);
}
