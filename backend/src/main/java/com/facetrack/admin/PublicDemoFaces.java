package com.facetrack.admin;

import java.sql.Timestamp;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.common.PublicDemo;

/**
 * Public demo only: the model was trained on drawn faces while the image was built (recognition-service/build_public_demo.py),
 * so nobody enrolls them in the dashboard. This adds the matching rows for the demo students and makes that model active.
 */
@Component
@Profile("demo")
@Order(3) // after the demo students exist
class PublicDemoFaces implements ApplicationRunner {
    private final PublicDemo demo;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final String modelVersion;
    private final int samples;

    PublicDemoFaces(PublicDemo demo, JdbcTemplate jdbc, Clock clock,
                    @Value("${facetrack.public-demo.model-version:lbph-public-demo}") String modelVersion,
                    @Value("${facetrack.public-demo.samples:6}") int samples) {
        this.demo = demo;
        this.jdbc = jdbc;
        this.clock = clock;
        this.modelVersion = modelVersion;
        this.samples = samples;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!demo.enabled()) return;
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                INSERT INTO face_enrollments (student_id, consent_recorded_at, consent_recorded_by, sample_count, last_sample_at)
                SELECT s.id, ?, (SELECT min(id) FROM users WHERE role = 'ADMIN'), ?, ? FROM students s
                WHERE s.student_code LIKE 'DEMO%' ON CONFLICT (student_id) DO NOTHING""", now, samples, now);
        jdbc.update("UPDATE recognition_models SET active = FALSE WHERE active AND model_version <> ?", modelVersion);
        jdbc.update("""
                INSERT INTO recognition_models (model_version, artifact_reference, distance_threshold, threshold_version, deployed_at, active)
                VALUES (?, 'drawn faces, public demo', 45, 'interim-45-20261222', ?, TRUE)
                ON CONFLICT (model_version) DO UPDATE SET active = TRUE""", modelVersion, now);
    }
}
