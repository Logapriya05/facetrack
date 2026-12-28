package com.facetrack.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import com.facetrack.IntegrationTestBase;
import com.facetrack.common.ApiException;
import com.facetrack.recognition.RecognitionModelRepository;
import com.fasterxml.jackson.databind.JsonNode;

import okhttp3.mockwebserver.MockResponse;

class AttendanceFlowIntegrationTest extends IntegrationTestBase {

    @Autowired AttendanceRecorder recorder;
    @Autowired RecognitionModelRepository models;

    @Test
    void knownStudentIsMarkedOnceAndRepeatIsIdempotent() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);

        pythonReturns("MATCH_CANDIDATE", "1001", 41.5);
        recognitionCheck(session, f.aliceToken()).andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("MARKED"))
                .andExpect(jsonPath("$.studentCode").value("1001"));

        // Second attempt: answered without calling Python again.
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.decision").value("ALREADY_RECORDED"));
        assertThat(count("select count(*) from attendance_records where session_id = ?", session)).isEqualTo(1);
        assertThat(count("select count(*) from audit_events where action = 'ATTENDANCE_MARKED'")).isEqualTo(1);
    }

    @Test
    void facultyKioskDuplicateReturnsAlreadyRecorded() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        pythonReturns("MATCH_CANDIDATE", "1002", 20.0);
        recognitionCheck(session, f.facultyToken()).andExpect(jsonPath("$.decision").value("MARKED"));
        pythonReturns("MATCH_CANDIDATE", "1002", 22.0);
        recognitionCheck(session, f.facultyToken()).andExpect(jsonPath("$.decision").value("ALREADY_RECORDED"));
        assertThat(count("select count(*) from attendance_records where session_id = ?", session)).isEqualTo(1);
    }

    @Test
    void uncertainOutcomesNeverMarkAttendance() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);

        pythonReturns("MATCH_CANDIDATE", "1001", 75.0); // above threshold 60
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.decision").value("MANUAL_REVIEW_REQUIRED"))
                .andExpect(jsonPath("$.reasonCode").value("LOW_CONFIDENCE"));

        pythonReturns("MATCH_CANDIDATE", "9999", 10.0); // label maps to no registered student
        recognitionCheck(session, f.facultyToken()).andExpect(jsonPath("$.reasonCode").value("UNKNOWN_CANDIDATE"));

        pythonReturns("MATCH_CANDIDATE", "2001", 10.0); // real student, other class
        recognitionCheck(session, f.facultyToken()).andExpect(jsonPath("$.reasonCode").value("NOT_ENROLLED"));

        pythonReturns("MATCH_CANDIDATE", "1002", 10.0); // Alice's upload looks like Bob
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.reasonCode").value("IDENTITY_MISMATCH"))
                .andExpect(jsonPath("$.studentCode").doesNotExist()); // never reveal Bob to Alice

        pythonReturns("NO_FACE", null, null);
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.decision").value("RETRY_CAPTURE"))
                .andExpect(jsonPath("$.reasonCode").value("NO_FACE"));

        pythonReturns("MULTIPLE_FACES", null, null);
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.reasonCode").value("MULTIPLE_FACES"));

        assertThat(count("select count(*) from attendance_records")).isZero();
        assertThat(count("select count(*) from recognition_results where session_id = ?", session)).isEqualTo(6);

        // Review queue shows identity problems (not capture retries) to faculty.
        body(getAs("/api/v1/attendance-sessions/" + session + "/records", f.facultyToken()).andExpect(status().isOk()))
                .get("reviewQueue").forEach(item -> assertThat(item.get("reasonCode").asText())
                        .isIn("LOW_CONFIDENCE", "UNKNOWN_CANDIDATE", "NOT_ENROLLED", "IDENTITY_MISMATCH"));
    }

    @Test
    void modelVersionMismatchNeedsReview() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        recognition.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody("""
                {"contractVersion":"1","status":"MATCH_CANDIDATE","candidateStudentId":"1001","distance":10,
                 "modelVersion":"lbph-retrained","quality":"ACCEPTABLE","faceCount":1}"""));
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.reasonCode").value("MODEL_VERSION_MISMATCH"));
    }

    @Test
    void pythonTimeoutOrOutageFallsBackSafely() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        recognition.enqueue(new MockResponse().setHeadersDelay(3, TimeUnit.SECONDS).setBody("{}"));
        recognitionCheck(session, f.aliceToken()).andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("MANUAL_REVIEW_REQUIRED"))
                .andExpect(jsonPath("$.reasonCode").value("RECOGNITION_TIMEOUT"));

        recognition.enqueue(new MockResponse().setResponseCode(503).setBody("{\"error\":\"MODEL_UNAVAILABLE\"}"));
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.reasonCode").value("RECOGNITION_MODEL_UNAVAILABLE"));
        assertThat(count("select count(*) from attendance_records")).isZero();
    }

    @Test
    void closedOrFutureSessionsRejectRecognition() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        int callsBefore = recognition.getRequestCount();
        postJson("/api/v1/attendance-sessions/" + session + "/close", f.facultyToken(), Map.of()).andExpect(status().isOk());
        recognitionCheck(session, f.aliceToken()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_ACCEPTING"));

        Instant now = Instant.now();
        long future = createdId(postJson("/api/v1/attendance-sessions", f.facultyToken(), Map.of("classSectionId", f.sectionId(),
                "startsAt", now.plus(1, ChronoUnit.HOURS).toString(), "endsAt", now.plus(2, ChronoUnit.HOURS).toString())));
        recognitionCheck(future, f.aliceToken()).andExpect(status().isConflict());
        assertThat(recognition.getRequestCount()).isEqualTo(callsBefore); // no biometric processing for rejected sessions
    }

    @Test
    void openSessionStopsAcceptingWhenItsWindowEnds() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        int callsBefore = recognition.getRequestCount();
        jdbc.update("update attendance_sessions set ends_at = now() - interval '1 second' where id = ?", session);
        assertThat(jdbc.queryForObject("select status from attendance_sessions where id = ?", String.class, session)).isEqualTo("OPEN");
        recognitionCheck(session, f.aliceToken()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_ACCEPTING"));
        assertThat(recognition.getRequestCount()).isEqualTo(callsBefore);
    }

    @Test
    void sessionCreationRequiresAssignmentAndValidWindow() throws Exception {
        Fixture f = fixture();
        Instant now = Instant.now();
        Map<String, Object> req = Map.of("classSectionId", f.sectionId(),
                "startsAt", now.toString(), "endsAt", now.plus(1, ChronoUnit.HOURS).toString());
        postJson("/api/v1/attendance-sessions", f.otherFacultyToken(), req).andExpect(status().isForbidden());
        postJson("/api/v1/attendance-sessions", f.aliceToken(), req).andExpect(status().isForbidden());
        postJson("/api/v1/attendance-sessions", f.facultyToken(), Map.of("classSectionId", f.sectionId(),
                "startsAt", now.toString(), "endsAt", now.minus(1, ChronoUnit.HOURS).toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        postJson("/api/v1/attendance-sessions", f.facultyToken(), Map.of("classSectionId", f.sectionId(),
                "startsAt", now.toString(), "endsAt", now.plus(9, ChronoUnit.HOURS).toString()))
                .andExpect(jsonPath("$.code").value("SESSION_TOO_LONG"));
    }

    @Test
    void authorizationBoundaries() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        getAs("/api/v1/attendance-sessions", null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        getAs("/api/v1/attendance-sessions/" + session + "/records", f.aliceToken()).andExpect(status().isForbidden());
        getAs("/api/v1/attendance-sessions/" + session + "/records", f.otherFacultyToken()).andExpect(status().isForbidden());
        getAs("/api/v1/admin/students", f.facultyToken()).andExpect(status().isForbidden());
        getAs("/api/v1/classes/" + f.sectionId() + "/attendance-report", f.aliceToken()).andExpect(status().isForbidden());
        recognitionCheck(session, f.outsiderToken()).andExpect(status().isForbidden()); // not enrolled
        recognitionCheck(session, f.otherFacultyToken()).andExpect(status().isForbidden()); // not assigned
        recognitionCheck(session, adminToken).andExpect(status().isForbidden());
        postJson("/api/v1/attendance-sessions/" + session + "/manual-attendance", f.aliceToken(),
                Map.of("studentId", f.aliceId(), "status", "PRESENT", "reason", "self")).andExpect(status().isForbidden());
        getAs("/api/v1/attendance-sessions", "not-a-jwt").andExpect(status().isUnauthorized());
    }

    @Test
    void manualFallbackAndAuditedCorrection() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        String url = "/api/v1/attendance-sessions/" + session + "/manual-attendance";

        postJson(url, f.facultyToken(), Map.of("studentId", f.bobId(), "status", "PRESENT"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.reason").exists());
        postJson(url, f.facultyToken(), Map.of("studentId", f.outsiderId(), "status", "PRESENT", "reason", "x"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_ENROLLED"));

        postJson(url, f.facultyToken(), Map.of("studentId", f.bobId(), "status", "PRESENT", "reason", "Camera unavailable"))
                .andExpect(jsonPath("$.decision").value("MARKED"));
        postJson(url, f.facultyToken(), Map.of("studentId", f.bobId(), "status", "PRESENT", "reason", "again"))
                .andExpect(jsonPath("$.decision").value("ALREADY_RECORDED"));
        postJson(url, f.facultyToken(), Map.of("studentId", f.bobId(), "status", "ABSENT", "reason", "Left after roll call"))
                .andExpect(jsonPath("$.decision").value("CORRECTED"));

        assertThat(jdbc.queryForObject("select status from attendance_records where student_id = ?", String.class, f.bobId())).isEqualTo("ABSENT");
        assertThat(jdbc.queryForMap("select previous_status, new_status, reason from attendance_corrections"))
                .containsEntry("previous_status", "PRESENT").containsEntry("new_status", "ABSENT").containsEntry("reason", "Left after roll call");
        assertThat(jdbc.queryForObject("select metadata from audit_events where action = 'ATTENDANCE_CORRECTED'", String.class))
                .contains("\"from\":\"PRESENT\"", "\"to\":\"ABSENT\"");
        assertThat(count("select count(*) from audit_events where action in ('MANUAL_ATTENDANCE','ATTENDANCE_CORRECTED')")).isEqualTo(2);

        // Manual fallback still works after the session is closed (faculty correction), recognition does not.
        postJson("/api/v1/attendance-sessions/" + session + "/close", f.facultyToken(), Map.of()).andExpect(status().isOk());
        postJson(url, f.facultyToken(), Map.of("studentId", f.aliceId(), "status", "PRESENT", "reason", "Verified in person"))
                .andExpect(jsonPath("$.decision").value("MARKED"));
    }

    @Test
    void concurrentDuplicateSubmissionsCreateExactlyOneRecord() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        long userId = jdbc.queryForObject("select user_id from faculty where id = ?", Long.class, f.facultyId());
        var model = models.findByActiveTrue().orElseThrow();
        var verdict = new AttendancePolicyService.Verdict(Decision.MARKED, null, f.aliceId());

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<AttendanceRecorder.Outcome>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return recorder.recordRecognition(session, userId, "MATCH_CANDIDATE", verdict, 10.0, model, "lbph-baseline", null);
            }));
        }
        start.countDown();
        Map<Decision, Integer> tally = new EnumMap<>(Decision.class);
        for (var fu : futures) tally.merge(fu.get(10, TimeUnit.SECONDS).decision(), 1, Integer::sum);
        pool.shutdown();

        assertThat(tally).containsEntry(Decision.MARKED, 1).containsEntry(Decision.ALREADY_RECORDED, threads - 1);
        assertThat(count("select count(*) from attendance_records where session_id = ? and student_id = ?", session, f.aliceId())).isEqualTo(1);
    }

    @Test
    void facultyDecisionWinsWhenManualAndRecognitionRace() throws Exception {
        Fixture f = fixture();
        long userId = jdbc.queryForObject("select user_id from faculty where id = ?", Long.class, f.facultyId());
        var model = models.findByActiveTrue().orElseThrow();
        var verdict = new AttendancePolicyService.Verdict(Decision.MARKED, null, f.aliceId());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                long session = openSession(f);
                CyclicBarrier start = new CyclicBarrier(2);
                var recognised = pool.submit(() -> {
                    start.await();
                    return recorder.recordRecognition(session, userId, "MATCH_CANDIDATE", verdict, 10.0, model, "lbph-baseline", null).decision();
                });
                var manual = pool.submit(() -> {
                    start.await();
                    return recorder.recordManual(session, f.aliceId(), AttendanceStatus.ABSENT, "Not in the room", null, userId).decision();
                });
                Decision r = recognised.get(10, TimeUnit.SECONDS), m = manual.get(10, TimeUnit.SECONDS);

                // Whichever insert is first, there is one row and it ends as the faculty member decided.
                assertThat(List.of(r, m)).isIn(List.of(Decision.MARKED, Decision.CORRECTED), List.of(Decision.ALREADY_RECORDED, Decision.MARKED));
                assertThat(jdbc.queryForList("select status from attendance_records where session_id = ?", String.class, session)).containsExactly("ABSENT");
                assertThat(count("""
                        select count(*) from attendance_corrections c join attendance_records r on r.id = c.attendance_record_id
                        where r.session_id = ? and c.previous_status = 'PRESENT' and c.new_status = 'ABSENT'""", session))
                        .isEqualTo(m == Decision.CORRECTED ? 1 : 0);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void studentsSeeOnlyTheirOwnAttendanceAndClassReportIsCorrect() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        pythonReturns("MATCH_CANDIDATE", "1001", 30.0);
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.decision").value("MARKED"));

        // Open session: Alice sees it as eligible and already recorded.
        getAs("/api/v1/students/me/sessions", f.aliceToken()).andExpect(jsonPath("$[0].alreadyRecorded").value(true));
        getAs("/api/v1/students/me/sessions", f.bobToken()).andExpect(jsonPath("$[0].alreadyRecorded").value(false));
        getAs("/api/v1/students/me/sessions", f.outsiderToken()).andExpect(jsonPath("$.length()").value(0));

        postJson("/api/v1/attendance-sessions/" + session + "/close", f.facultyToken(), Map.of()).andExpect(status().isOk());

        getAs("/api/v1/students/me/attendance", f.aliceToken()).andExpect(jsonPath("$.present").value(1))
                .andExpect(jsonPath("$.sessions.length()").value(1));
        getAs("/api/v1/students/me/attendance", f.bobToken()).andExpect(jsonPath("$.absent").value(1))
                .andExpect(jsonPath("$.sessions[0].status").value("ABSENT"));
        getAs("/api/v1/students/me/attendance", f.outsiderToken()).andExpect(jsonPath("$.sessions.length()").value(0));
        getAs("/api/v1/students/me/attendance", f.facultyToken()).andExpect(status().isForbidden());

        getAs("/api/v1/classes/" + f.sectionId() + "/attendance-report", f.facultyToken()).andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionsCounted").value(1))
                .andExpect(jsonPath("$.students[0].studentCode").value("1001"))
                .andExpect(jsonPath("$.students[0].attendanceRate").value(100.0))
                .andExpect(jsonPath("$.students[1].attendanceRate").value(0.0));
        String csv = getAs("/api/v1/classes/" + f.sectionId() + "/attendance-report?format=csv", adminToken)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(csv).startsWith("student_code,").contains("\"1001\",\"Alice\",1,1,0,100.0");
    }

    @Test
    void sessionsBeforeAStudentJoinedAreNotAbsences() throws Exception {
        Fixture f = fixture();
        long early = openSession(f);
        postJson("/api/v1/attendance-sessions/" + early + "/close", f.facultyToken(), Map.of()).andExpect(status().isOk());
        enroll(f.outsiderId(), f.sectionId()); // Olivia joins late
        String report = "/api/v1/classes/" + f.sectionId() + "/attendance-report";
        String records = "/api/v1/attendance-sessions/" + early + "/records";

        getAs("/api/v1/students/me/attendance", f.outsiderToken()).andExpect(jsonPath("$.absent").value(0));
        getAs("/api/v1/students/me/attendance", f.bobToken()).andExpect(jsonPath("$.absent").value(1));
        getAs(report, f.facultyToken()).andExpect(jsonPath("$.students[2].studentCode").value("2001"))
                .andExpect(jsonPath("$.students[2].sessionsCounted").value(0)).andExpect(jsonPath("$.students[2].absent").value(0))
                .andExpect(jsonPath("$.students[2].attendanceRate").isEmpty()).andExpect(jsonPath("$.students[1].absent").value(1));
        getAs(records, f.facultyToken()).andExpect(jsonPath("$.roster.length()").value(2)).andExpect(jsonPath("$.absentCount").value(2));

        // A later session counts, and so does an earlier one if faculty marked her in it
        long later = openSession(f);
        postJson("/api/v1/attendance-sessions/" + later + "/close", f.facultyToken(), Map.of()).andExpect(status().isOk());
        mark(early, f, f.outsiderId());
        getAs(report, f.facultyToken()).andExpect(jsonPath("$.students[2].sessionsCounted").value(2))
                .andExpect(jsonPath("$.students[2].present").value(1)).andExpect(jsonPath("$.students[2].absent").value(1));
    }

    @Test
    void historyIsKeptAfterLeavingAndTimeAwayIsNotAbsence() throws Exception {
        Fixture f = fixture();
        long bobEnrollment = jdbc.queryForObject("select id from enrollments where student_id = ?", Long.class, f.bobId());
        String report = "/api/v1/classes/" + f.sectionId() + "/attendance-report";
        String mine = "/api/v1/students/me/attendance";
        long attended = closedSession(f), missed = closedSession(f);
        mark(attended, f, f.bobId());

        setEnrollment(bobEnrollment, "DROPPED");
        long whileAway = closedSession(f);
        getAs(mine, f.bobToken()).andExpect(jsonPath("$.present").value(1)).andExpect(jsonPath("$.absent").value(1));
        getAs(report, f.facultyToken()).andExpect(jsonPath("$.students[1].studentCode").value("1002"))
                .andExpect(jsonPath("$.students[1].enrollmentStatus").value("DROPPED"))
                .andExpect(jsonPath("$.students[1].sessionsCounted").value(2)).andExpect(jsonPath("$.students[1].attendanceRate").value(50.0));
        getAs("/api/v1/attendance-sessions/" + missed + "/records", f.facultyToken()).andExpect(jsonPath("$.roster.length()").value(2));
        getAs("/api/v1/attendance-sessions/" + whileAway + "/records", f.facultyToken()).andExpect(jsonPath("$.roster.length()").value(1));
        mark(missed, f, f.bobId()); // a session from before leaving can still be corrected, one after it cannot be marked
        postJson("/api/v1/attendance-sessions/" + whileAway + "/manual-attendance", f.facultyToken(),
                Map.of("studentId", f.bobId(), "status", "PRESENT", "reason", "x")).andExpect(status().isConflict());

        setEnrollment(bobEnrollment, "ACTIVE");
        setEnrollment(bobEnrollment, "ACTIVE"); // a repeated click adds no second stay
        closedSession(f);
        getAs(mine, f.bobToken()).andExpect(jsonPath("$.present").value(2)).andExpect(jsonPath("$.absent").value(1));
        getAs(report, f.facultyToken()).andExpect(jsonPath("$.students[1].enrollmentStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.students[1].sessionsCounted").value(3)).andExpect(jsonPath("$.students[0].sessionsCounted").value(4));
        assertThat(count("select count(*) from enrollment_periods where enrollment_id = ?", bobEnrollment)).isEqualTo(2);
    }

    @Test
    void longListsComeInPages() throws Exception {
        Fixture f = fixture();
        long first = closedSession(f), second = closedSession(f), third = closedSession(f);
        String list = "/api/v1/attendance-sessions?size=2&page=";
        getAs(list + 0, f.facultyToken()).andExpect(header().string("X-Total-Count", "3"))
                .andExpect(jsonPath("$[*].id", contains((int) third, (int) second)));
        getAs(list + 1, f.facultyToken()).andExpect(jsonPath("$[*].id", contains((int) first)));
        getAs(list + 0, f.otherFacultyToken()).andExpect(header().string("X-Total-Count", "0"));

        getAs("/api/v1/admin/students?size=2", adminToken).andExpect(header().string("X-Total-Count", "3")).andExpect(jsonPath("$.length()").value(2));
        getAs("/api/v1/admin/students?search=aLi", adminToken).andExpect(jsonPath("$[*].studentCode", contains("1001")));
        getAs("/api/v1/admin/students?search=100", adminToken).andExpect(jsonPath("$.length()").value(2));
        getAs("/api/v1/admin/students?search=%25", adminToken).andExpect(jsonPath("$.length()").value(0)); // % is not a wildcard
        getAs("/api/v1/admin/faculty?size=1&page=1", adminToken).andExpect(jsonPath("$[0].displayName").value("Prof G"));
        getAs("/api/v1/admin/audit-events?size=1", adminToken).andExpect(jsonPath("$.length()").value(1));

        jdbc.update("insert into audit_events (action, entity_type, created_at) select 'TEST', 'test', now() from generate_series(1, 300)");
        getAs("/api/v1/admin/audit-events?size=5000&page=-1", adminToken).andExpect(jsonPath("$.length()").value(200));
    }

    @Test
    void reviewQueueNamesTheSignedInStudentAndClearsWhenTheyAreMarked() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        pythonReturns("MATCH_CANDIDATE", "1002", 10.0); // Alice is signed in, the face looks like Bob
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.reasonCode").value("IDENTITY_MISMATCH"));
        recognition.enqueue(new MockResponse().setResponseCode(503)); // no suggestion at all
        recognitionCheck(session, f.aliceToken());

        var queue = reviewQueue(session, f);
        assertThat(queue).hasSize(2);
        assertThat(queue).allMatch(r -> r.get("signedInStudentCode").asText().equals("1001"));
        assertThat(queue.get(1).get("candidateStudentCode").asText()).isEqualTo("1002");

        mark(session, f, f.bobId()); // says nothing about Alice's attempts
        assertThat(reviewQueue(session, f)).hasSize(2);
        mark(session, f, f.aliceId());
        assertThat(reviewQueue(session, f)).isEmpty();
    }

    @Test
    void facultyCanDismissAKioskAttemptWithoutASuggestion() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        recognition.enqueue(new MockResponse().setResponseCode(503));
        recognitionCheck(session, f.facultyToken());
        var item = reviewQueue(session, f).get(0);
        assertThat(item.get("signedInStudentId").isNull()).isTrue();

        String url = "/api/v1/attendance-sessions/" + session + "/reviews/" + item.get("recognitionResultId").asLong() + "/dismiss";
        postJson(url, f.aliceToken(), Map.of()).andExpect(status().isForbidden());
        postJson(url, f.otherFacultyToken(), Map.of()).andExpect(status().isForbidden());
        postJson("/api/v1/attendance-sessions/" + session + "/reviews/99999/dismiss", f.facultyToken(), Map.of()).andExpect(status().isNotFound());
        postJson(url, f.facultyToken(), Map.of()).andExpect(status().isNoContent());
        postJson(url, f.facultyToken(), Map.of()).andExpect(status().isNoContent());

        assertThat(reviewQueue(session, f)).isEmpty();
        assertThat(count("select count(*) from recognition_results")).isEqualTo(1);
        assertThat(count("select count(*) from attendance_records")).isZero();
        assertThat(count("select count(*) from audit_events where action = 'REVIEW_DISMISSED'")).isEqualTo(1);
    }

    @Test
    void studentsMustUseTheCameraUnlessUploadsAreTurnedOn() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        var saved = new MockMultipartFile("image", "x.png", "image/png", PNG);
        String url = "/api/v1/attendance-sessions/" + session + "/recognition-check";
        for (String source : new String[] {null, "upload", "CAMERA"}) {
            var request = multipart(url).file(saved).header("Authorization", "Bearer " + f.aliceToken());
            if (source != null) request.param("source", source);
            mvc.perform(request).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PHOTO_UPLOAD_DISABLED"));
        }
        assertThat(count("select count(*) from recognition_results")).isZero();
        getAs("/api/v1/auth/me", f.aliceToken()).andExpect(jsonPath("$.photoUploadAllowed").value(false));

        // Faculty can mark anyone by hand anyway, so the kiosk may use a saved photo
        pythonReturns("MATCH_CANDIDATE", "1001", 10.0);
        mvc.perform(multipart(url).file(saved).header("Authorization", "Bearer " + f.facultyToken()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.decision").value("MARKED"));
    }

    @Test
    void oneStudentCannotFloodTheReviewQueue() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        for (int i = 0; i < 9; i++) {
            pythonReturns("MATCH_CANDIDATE", "1002", 10.0);
            recognitionCheck(session, f.aliceToken()).andExpect(status().isOk());
        }
        // Six more reach the database at the same moment: only one place is left
        long userId = jdbc.queryForObject("select user_id from students where id = ?", Long.class, f.aliceId());
        var verdict = new AttendancePolicyService.Verdict(Decision.MANUAL_REVIEW_REQUIRED, "LOW_CONFIDENCE", null);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CyclicBarrier start = new CyclicBarrier(6);
        List<Future<Boolean>> stored = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            stored.add(pool.submit(() -> {
                start.await();
                try {
                    recorder.recordRecognition(session, userId, "MATCH_CANDIDATE", verdict, 60.0, null, "lbph-baseline", 10);
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            }));
        }
        int accepted = 0;
        for (var s : stored) if (s.get(10, TimeUnit.SECONDS)) accepted++;
        pool.shutdown();
        assertThat(accepted).isEqualTo(1);
        assertThat(reviewQueue(session, f)).hasSize(10);

        recognitionCheck(session, f.aliceToken()).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_CHECK_INS"));
        pythonReturns("MATCH_CANDIDATE", "1002", 10.0); // other students and faculty are not affected
        recognitionCheck(session, f.bobToken()).andExpect(jsonPath("$.decision").value("MARKED"));
        mark(session, f, f.aliceId());
    }

    private List<JsonNode> reviewQueue(long session, Fixture f) throws Exception {
        var items = new ArrayList<JsonNode>();
        body(getAs("/api/v1/attendance-sessions/" + session + "/records", f.facultyToken()).andExpect(status().isOk()))
                .get("reviewQueue").forEach(items::add);
        return items;
    }

    private long closedSession(Fixture f) throws Exception {
        long session = openSession(f);
        postJson("/api/v1/attendance-sessions/" + session + "/close", f.facultyToken(), Map.of()).andExpect(status().isOk());
        return session;
    }

    private void setEnrollment(long id, String status) throws Exception {
        mvc.perform(patch("/api/v1/admin/enrollments/" + id + "/status").contentType("application/json")
                .content("{\"status\":\"" + status + "\"}").header("Authorization", "Bearer " + adminToken)).andExpect(status().isOk());
    }

    private void mark(long session, Fixture f, long studentId) throws Exception {
        postJson("/api/v1/attendance-sessions/" + session + "/manual-attendance", f.facultyToken(),
                Map.of("studentId", studentId, "status", "PRESENT", "reason", "Seen in class")).andExpect(status().isOk());
    }
}
