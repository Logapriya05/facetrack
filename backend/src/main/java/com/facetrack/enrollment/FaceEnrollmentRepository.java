package com.facetrack.enrollment;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface FaceEnrollmentRepository extends JpaRepository<FaceEnrollment, Long> {
    List<FaceEnrollment> findByStudentIdIn(Collection<Long> studentIds);
    Optional<FaceEnrollment> findByStudentId(Long studentId);

    /** Codes of active students with consent: the only faces the model may be trained on. */
    @Query("""
           select s.studentCode from Student s, FaceEnrollment f
           where f.studentId = s.id and f.status = com.facetrack.enrollment.FaceEnrollment.Status.ACTIVE
             and s.status = com.facetrack.common.RecordStatus.ACTIVE
           order by s.studentCode""")
    List<String> findTrainableStudentCodes();
}
