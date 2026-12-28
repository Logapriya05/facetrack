package com.facetrack.session;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AttendanceSessionRepository extends JpaRepository<AttendanceSession, Long> {
    Page<AttendanceSession> findByClassSectionIdIn(Collection<Long> sectionIds, Pageable pageable);

    @Query("""
           select s from AttendanceSession s
           where s.classSectionId in :sectionIds
             and s.startsAt >= :from and s.startsAt < :to
           order by s.startsAt
           """)
    List<AttendanceSession> findInSectionsBetween(Collection<Long> sectionIds, Instant from, Instant to);

    @Query("""
           select s from AttendanceSession s
           where s.classSectionId in :sectionIds and s.status = com.facetrack.session.SessionStatus.OPEN
             and s.startsAt <= :now and s.endsAt > :now
           order by s.endsAt
           """)
    List<AttendanceSession> findAcceptingIn(Collection<Long> sectionIds, Instant now);
}
