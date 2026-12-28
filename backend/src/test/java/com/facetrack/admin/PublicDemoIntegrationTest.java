package com.facetrack.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import com.facetrack.IntegrationTestBase;

/** What a stranger with the public sign-ins can and cannot do. */
@ActiveProfiles("demo")
@TestPropertySource(properties = {"facetrack.public-demo.enabled=true", "facetrack.public-demo.model-version=lbph-baseline"})
@DirtiesContext // stops the demo scheduler before other test classes run
class PublicDemoIntegrationTest extends IntegrationTestBase {
    @Autowired DemoDataSeeder seeder;
    @Autowired PublicDemoFaces faces;
    @Autowired DemoLiveSession live;

    @DynamicPropertySource
    static void samplePhoto(DynamicPropertyRegistry r) throws IOException {
        Path folder = Files.createTempDirectory("sample-photos");
        Files.write(folder.resolve("DEMO1001.png"), PNG);
        r.add("facetrack.public-demo.photos", folder::toString);
    }

    @BeforeEach
    void seed() {
        seeder.run(new DefaultApplicationArguments());
        faces.run(new DefaultApplicationArguments());
        faces.run(new DefaultApplicationArguments()); // a second start must not add or fail
        live.onStart();
    }

    @Test
    void adminCanLookButNotChange() throws Exception {
        getAs("/api/v1/admin/students", adminToken).andExpect(status().isOk()).andExpect(jsonPath("$[0].faceSamples").value(6));
        long student = count("SELECT min(id)::int FROM students");
        for (var request : new org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder[] {
                post("/api/v1/admin/courses").content("{\"code\":\"X1\",\"title\":\"X\"}"),
                patch("/api/v1/admin/students/" + student + "/status").content("{\"status\":\"INACTIVE\"}"),
                post("/api/v1/admin/students/" + student + "/password").content("{\"newPassword\":\"changed-by-visitor\"}"),
                post("/api/v1/admin/students/" + student + "/face-enrollment/consent").content("{\"consentConfirmed\":true}"),
                delete("/api/v1/admin/students/" + student + "/face-enrollment"),
                post("/api/v1/admin/recognition-models/train"),
                post("/api/v1/auth/password").content("{\"currentPassword\":\"admin-password-123\",\"newPassword\":\"changed-by-visitor\"}")})
            mvc.perform(request.contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PUBLIC_DEMO_READ_ONLY"));
        mvc.perform(multipart("/api/v1/admin/students/" + student + "/face-enrollment/samples")
                        .file(new MockMultipartFile("image", "x.png", "image/png", PNG)).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PUBLIC_DEMO_READ_ONLY"));
        assertThat(count("SELECT count(*) FROM courses")).isEqualTo(4);
    }

    @Test
    void onlySamplePhotosReachTheRecognitionService() throws Exception {
        String token = login("student1001@facetrack.local", DemoDataSeeder.DEMO_PASSWORD);
        long session = count("SELECT id::int FROM attendance_sessions WHERE status = 'OPEN'");
        int sent = recognition.getRequestCount();
        mvc.perform(multipart("/api/v1/attendance-sessions/" + session + "/recognition-check")
                        .file(new MockMultipartFile("image", "me.png", "image/png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 9}))
                        .param("source", "camera").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PUBLIC_DEMO_SAMPLE_ONLY"));
        assertThat(recognition.getRequestCount()).isEqualTo(sent);

        pythonReturns("MATCH_CANDIDATE", "DEMO1001", 20.0);
        recognitionCheck(session, token).andExpect(status().isOk()).andExpect(jsonPath("$.decision").value("MARKED"));
    }

    @Test
    void visitorsTextIsNotShownAndTheLiveSessionComesBack() throws Exception {
        String faculty = login("faculty@facetrack.local", DemoDataSeeder.DEMO_PASSWORD);
        long open = count("SELECT id::int FROM attendance_sessions WHERE status = 'OPEN'");
        long section = count("SELECT class_section_id::int FROM attendance_sessions WHERE id = ?", open);
        postJson("/api/v1/attendance-sessions", faculty, Map.of("classSectionId", section, "title", "something rude",
                "startsAt", Instant.now().plusSeconds(3600).toString(), "endsAt", Instant.now().plusSeconds(7200).toString()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.title").value("Visitor session"));
        long student = count("SELECT min(id)::int FROM students");
        for (String status : new String[] {"PRESENT", "ABSENT"}) // the second one is a correction
            postJson("/api/v1/attendance-sessions/" + open + "/manual-attendance", faculty,
                    Map.of("studentId", student, "status", status, "reason", "something rude")).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM audit_events WHERE metadata::text LIKE '%rude%'")).isZero();
        assertThat(count("SELECT count(*) FROM attendance_corrections WHERE reason = 'Marked by a demo visitor'")).isPositive();

        postJson("/api/v1/attendance-sessions/" + open + "/close", faculty, Map.of()).andExpect(status().isOk());
        live.renew();
        getAs("/api/v1/students/me/sessions", login("student1002@facetrack.local", DemoDataSeeder.DEMO_PASSWORD))
                .andExpect(jsonPath("$", hasSize(1)));
    }
}
