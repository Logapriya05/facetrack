package com.facetrack.attendance;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface AttendanceRecordRepository extends JpaRepository<AttendanceRecord, Long> {
    List<AttendanceRecord> findBySessionId(Long sessionId);
    List<AttendanceRecord> findBySessionIdIn(Collection<Long> sessionIds);
    List<AttendanceRecord> findByStudentIdAndSessionIdIn(Long studentId, Collection<Long> sessionIds);
    boolean existsBySessionIdAndStudentId(Long sessionId, Long studentId);
    long countBySessionIdAndStudentId(Long sessionId, Long studentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AttendanceRecord r where r.sessionId = :sessionId and r.studentId = :studentId")
    Optional<AttendanceRecord> lockBySessionAndStudent(Long sessionId, Long studentId);
}
