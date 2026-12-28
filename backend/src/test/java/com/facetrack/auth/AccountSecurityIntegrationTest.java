package com.facetrack.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.facetrack.IntegrationTestBase;
import com.facetrack.common.ApiException;

/** Tokens that stop working early, password changes and the limit on wrong passwords. */
class AccountSecurityIntegrationTest extends IntegrationTestBase {

    @Test
    void requestMistakesAreNotServerErrors() throws Exception {
        getAs("/api/v1/no-such-page", adminToken).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        getAs("/api/v1/admin/recognition-models/train", adminToken).andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Allow", "POST"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/login")
                        .contentType("text/plain").content("hello"))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void firstPasswordAndReenrollmentFollowTheSameRulesAsLaterOnes() throws Exception {
        postJson("/api/v1/admin/students", adminToken, java.util.Map.of("studentCode", "3001", "displayName", "Long",
                "email", "long@test.local", "initialPassword", "é".repeat(72)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PASSWORD_TOO_LONG"));

        Fixture f = fixture();
        long enrollment = jdbc.queryForObject("select id from enrollments where student_id = ?", Long.class, f.aliceId());
        String url = "/api/v1/admin/enrollments/" + enrollment + "/status";
        patchStatus(url, "DROPPED").andExpect(status().isOk());
        setStatus(f.aliceId(), "INACTIVE");
        patchStatus(url, "ACTIVE").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STUDENT_INACTIVE"));
    }

    private org.springframework.test.web.servlet.ResultActions patchStatus(String url, String value) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(url)
                .contentType("application/json").content("{\"status\":\"" + value + "\"}").header("Authorization", "Bearer " + adminToken));
    }
    private static final String ME = "/api/v1/auth/me";

    @Test
    void deactivatedAccountLosesAccessAtOnce() throws Exception {
        Fixture f = fixture();
        getAs(ME, f.aliceToken()).andExpect(status().isOk());
        setStatus(f.aliceId(), "INACTIVE");
        getAs(ME, f.aliceToken()).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        getAs(ME, f.bobToken()).andExpect(status().isOk());
        setStatus(f.aliceId(), "ACTIVE");
        getAs(ME, f.aliceToken()).andExpect(status().isOk());
    }

    @Test
    void changingThePasswordEndsEarlierSignIns() throws Exception {
        Fixture f = fixture();
        changePassword(f.aliceToken(), "wrong-password", "new-password-1").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WRONG_PASSWORD"));
        changePassword(f.aliceToken(), "student-pass-1", "short").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        changePassword(f.aliceToken(), "student-pass-1", "\u20ac".repeat(30)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PASSWORD_TOO_LONG"));

        Thread.sleep(1100); // token times have whole seconds
        String fresh = body(changePassword(f.aliceToken(), "student-pass-1", "new-password-1").andExpect(status().isOk()))
                .get("accessToken").asText();
        getAs(ME, f.aliceToken()).andExpect(status().isUnauthorized());
        getAs(ME, fresh).andExpect(status().isOk());
        signIn("alice@test.local", "student-pass-1").andExpect(status().isUnauthorized());
        login("alice@test.local", "new-password-1");
        assertThat(count("select count(*) from audit_events where action = 'PASSWORD_CHANGED'")).isEqualTo(1);
    }

    @Test
    void onlyAdminsCanResetSomeoneElsesPassword() throws Exception {
        Fixture f = fixture();
        Map<String, String> body = Map.of("newPassword", "reset-password-1");
        String alice = "/api/v1/admin/students/" + f.aliceId() + "/password";
        postJson(alice, f.bobToken(), body).andExpect(status().isForbidden());
        postJson(alice, f.facultyToken(), body).andExpect(status().isForbidden());
        postJson("/api/v1/admin/students/99999/password", adminToken, body).andExpect(status().isNotFound());

        postJson(alice, adminToken, body).andExpect(status().isNoContent());
        login("alice@test.local", "reset-password-1");
        postJson("/api/v1/admin/faculty/" + f.facultyId() + "/password", adminToken, body).andExpect(status().isNoContent());
        login("f@test.local", "reset-password-1");
    }

    @Test
    void tooManyWrongPasswordsBlockThatEmailOnly() throws Exception {
        Fixture f = fixture();
        for (String email : new String[] {"alice@test.local", "nobody@test.local"}) {
            for (int i = 0; i < LoginThrottle.MAX_FAILURES; i++) signIn(email, "wrong-password").andExpect(status().isUnauthorized());
            signIn(email, "student-pass-1").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
        }
        signIn("ALICE@test.local", "student-pass-1").andExpect(status().isTooManyRequests());
        login("bob@test.local", "student-pass-1");
        // An admin reset lets the person in again
        postJson("/api/v1/admin/students/" + f.aliceId() + "/password", adminToken, Map.of("newPassword", "reset-password-1"))
                .andExpect(status().isNoContent());
        login("alice@test.local", "reset-password-1");
    }

    @Test
    void theBlockEndsWithItsWindow() {
        Instant[] now = {Instant.parse("2026-01-01T10:00:00Z")};
        LoginThrottle throttle = new LoginThrottle(new Clock() {
            @Override public Instant instant() { return now[0]; }
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        });
        for (int i = 0; i < LoginThrottle.MAX_FAILURES; i++) throttle.attempt("a@test.local");
        assertThatThrownBy(() -> throttle.attempt("a@test.local")).isInstanceOf(ApiException.class);
        now[0] = now[0].plus(LoginThrottle.WINDOW);
        throttle.attempt("a@test.local");
    }

    private ResultActions signIn(String email, String password) throws Exception {
        return postJson("/api/v1/auth/login", null, Map.of("email", email, "password", password));
    }

    private ResultActions changePassword(String token, String current, String next) throws Exception {
        return postJson("/api/v1/auth/password", token, Map.of("currentPassword", current, "newPassword", next));
    }

    private void setStatus(long studentId, String status) throws Exception {
        mvc.perform(patch("/api/v1/admin/students/" + studentId + "/status").header("Authorization", "Bearer " + adminToken)
                .contentType("application/json").content("{\"status\":\"" + status + "\"}")).andExpect(status().isOk());
    }
}
