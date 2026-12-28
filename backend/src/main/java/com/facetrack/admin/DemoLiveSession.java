package com.facetrack.admin;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.facetrack.common.PublicDemo;
import com.facetrack.session.AttendanceSession;
import com.facetrack.session.AttendanceSessionRepository;

/**
 * Demo profile only: keeps one session open in the demo CS301 class, so the student check-in page is never empty.
 * It touches nothing unless the database was filled by {@link DemoDataSeeder} (student DEMO1001 exists).
 */
@Configuration
@Profile("demo")
@EnableScheduling
class DemoLiveSession {
    static final String TITLE = "Live demo session";
    static final Duration LENGTH = Duration.ofHours(4);

    private final AttendanceSessionRepository sessions;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final PublicDemo publicDemo;

    DemoLiveSession(AttendanceSessionRepository sessions, JdbcTemplate jdbc, Clock clock, PublicDemo publicDemo) {
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.clock = clock;
        this.publicDemo = publicDemo;
    }

    /** A restart always gives an open session, even if the last one was closed by hand. */
    @EventListener(ApplicationReadyEvent.class)
    void onStart() {
        openUnless("status = 'OPEN' AND starts_at <= ? AND ends_at > ?");
    }

    /**
     * Replaces an expired session. One closed by hand stays closed until its planned end, so "Close session" can be shown.
     * In the public demo it is replaced within a minute, or one visitor could end check-in for all the others.
     */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    void renew() {
        if (publicDemo.enabled()) onStart();
        else openUnless("starts_at <= ? AND ends_at > ?");
    }

    private void openUnless(String condition) {
        Instant now = clock.instant();
        List<Map<String, Object>> demoClass = jdbc.queryForList("""
                SELECT cs.id AS section_id, fa.faculty_id FROM class_sections cs
                JOIN courses c ON c.id = cs.course_id AND c.code = 'CS301'
                JOIN faculty_assignments fa ON fa.class_section_id = cs.id
                JOIN enrollments e ON e.class_section_id = cs.id
                JOIN students s ON s.id = e.student_id AND s.student_code = 'DEMO1001'
                ORDER BY cs.id, fa.id LIMIT 1""");
        if (demoClass.isEmpty()) return;
        Long sectionId = (Long) demoClass.get(0).get("section_id");
        Integer current = jdbc.queryForObject("SELECT count(*) FROM attendance_sessions WHERE class_section_id = ? AND " + condition,
                Integer.class, sectionId, Timestamp.from(now), Timestamp.from(now));
        if (current != null && current > 0) return;
        sessions.save(new AttendanceSession(sectionId, (Long) demoClass.get(0).get("faculty_id"), TITLE, now, now.plus(LENGTH), now));
    }
}
