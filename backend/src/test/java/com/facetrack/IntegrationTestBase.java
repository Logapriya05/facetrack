package com.facetrack;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/**
 * Full Spring context against a real PostgreSQL (TEST_DB_URL) with Flyway migrations,
 * and a MockWebServer standing in for the Python recognition service.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestBase {
    protected static final MockWebServer recognition = startServer();
    protected static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 1, 2, 3};

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper json;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected PasswordEncoder encoder;

    protected String adminToken;

    private static MockWebServer startServer() {
        try {
            MockWebServer s = new MockWebServer();
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("facetrack.recognition.base-url", () -> recognition.url("/").toString());
    }

    @AfterAll
    static void drain() throws InterruptedException {
        while (recognition.takeRequest(10, java.util.concurrent.TimeUnit.MILLISECONDS) != null) { /* drop */ }
    }

    @BeforeEach
    void resetDatabase() throws Exception {
        jdbc.execute("""
                TRUNCATE face_enrollments, audit_events, attendance_corrections, attendance_records, recognition_results,
                         attendance_sessions, faculty_assignments, enrollments, class_sections, courses,
                         students, faculty, users, recognition_models RESTART IDENTITY CASCADE""");
        jdbc.update("""
                INSERT INTO recognition_models (model_version, artifact_reference, distance_threshold, threshold_version, active)
                VALUES ('lbph-baseline', 'test', 60, 'test-threshold', TRUE)""");
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('admin@test.local', ?, 'ADMIN')",
                encoder.encode("admin-password-123"));
        adminToken = login("admin@test.local", "admin-password-123");
    }

    // ---------- HTTP helpers ----------

    protected String login(String email, String password) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("accessToken").asText();
    }

    protected ResultActions postJson(String url, String token, Object body) throws Exception {
        var req = post(url).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (token != null) req.header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    protected ResultActions getAs(String url, String token) throws Exception {
        var req = get(url);
        if (token != null) req.header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    protected JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    protected long createdId(ResultActions r) throws Exception {
        return body(r.andExpect(status().isCreated())).get("id").asLong();
    }

    protected ResultActions recognitionCheck(long sessionId, String token) throws Exception {
        return mvc.perform(multipart("/api/v1/attendance-sessions/" + sessionId + "/recognition-check")
                .file(new MockMultipartFile("image", "x.png", "image/png", PNG)).param("source", "camera")
                .header("Authorization", "Bearer " + token));
    }

    protected void pythonReturns(String status, String candidate, Double distance) {
        String body = """
                {"contractVersion":"1","status":"%s","candidateStudentId":%s,"distance":%s,
                 "modelVersion":"lbph-baseline","quality":"ACCEPTABLE","reasonCode":null,"faceCount":1}"""
                .formatted(status, candidate == null ? "null" : "\"" + candidate + "\"", distance == null ? "null" : distance);
        recognition.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody(body));
    }

    // ---------- fixture: one class with an assigned faculty and enrolled students ----------

    protected record Fixture(long sectionId, long otherSectionId, long facultyId, String facultyToken,
                             String otherFacultyToken, long aliceId, String aliceToken, long bobId, String bobToken,
                             long outsiderId, String outsiderToken) {}

    protected Fixture fixture() throws Exception {
        long course = createdId(postJson("/api/v1/admin/courses", adminToken, Map.of("code", "CS101", "title", "Intro")));
        long section = createdId(postJson("/api/v1/admin/class-sections", adminToken,
                Map.of("courseId", course, "sectionName", "A", "academicTerm", "2026")));
        long other = createdId(postJson("/api/v1/admin/class-sections", adminToken,
                Map.of("courseId", course, "sectionName", "B", "academicTerm", "2026")));
        long fac = createdId(postJson("/api/v1/admin/faculty", adminToken,
                Map.of("displayName", "Prof F", "email", "f@test.local", "initialPassword", "faculty-pass-1")));
        createdId(postJson("/api/v1/admin/faculty", adminToken,
                Map.of("displayName", "Prof G", "email", "g@test.local", "initialPassword", "faculty-pass-1")));
        postJson("/api/v1/admin/faculty-assignments", adminToken, Map.of("facultyId", fac, "classSectionId", section))
                .andExpect(status().isCreated());
        long alice = student("1001", "Alice", "alice@test.local");
        long bob = student("1002", "Bob", "bob@test.local");
        long outsider = student("2001", "Olivia", "olivia@test.local");
        enroll(alice, section);
        enroll(bob, section);
        enroll(outsider, other);
        for (long id : new long[] {alice, bob, outsider}) consent(id);
        return new Fixture(section, other, fac, login("f@test.local", "faculty-pass-1"), login("g@test.local", "faculty-pass-1"),
                alice, login("alice@test.local", "student-pass-1"), bob, login("bob@test.local", "student-pass-1"),
                outsider, login("olivia@test.local", "student-pass-1"));
    }

    protected long student(String code, String name, String email) throws Exception {
        return createdId(postJson("/api/v1/admin/students", adminToken,
                Map.of("studentCode", code, "displayName", name, "email", email, "initialPassword", "student-pass-1")));
    }

    protected void consent(long studentId) {
        jdbc.update("INSERT INTO face_enrollments (student_id, consent_recorded_at, consent_recorded_by) VALUES (?, now(), 1)", studentId);
    }

    protected void enroll(long studentId, long sectionId) throws Exception {
        postJson("/api/v1/admin/enrollments", adminToken, Map.of("studentId", studentId, "classSectionId", sectionId))
                .andExpect(status().isCreated());
    }

    protected long openSession(Fixture f) throws Exception {
        Instant now = Instant.now();
        return createdId(postJson("/api/v1/attendance-sessions", f.facultyToken(), Map.of(
                "classSectionId", f.sectionId(), "title", "Lecture",
                "startsAt", now.minus(5, ChronoUnit.MINUTES).toString(), "endsAt", now.plus(1, ChronoUnit.HOURS).toString())));
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }
}
