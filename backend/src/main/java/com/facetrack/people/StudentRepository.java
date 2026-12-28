package com.facetrack.people;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StudentRepository extends JpaRepository<Student, Long> {
    Optional<Student> findByUserId(Long userId);
    List<Student> findByUserIdIn(Collection<Long> userIds);
    Optional<Student> findByStudentCode(String studentCode);
    boolean existsByStudentCode(String studentCode);

    /** search: part of the code or name, empty for all. reviewOnly: inactive students who still have face samples. */
    @Query("""
           select s from Student s
           where (locate(lower(:search), lower(s.studentCode)) > 0 or locate(lower(:search), lower(s.displayName)) > 0 or :search = '')
             and (:reviewOnly = false or (s.status = com.facetrack.common.RecordStatus.INACTIVE
                  and exists (select f.id from FaceEnrollment f where f.studentId = s.id and f.sampleCount > 0)))
           """)
    Page<Student> search(String search, boolean reviewOnly, Pageable pageable);
}
