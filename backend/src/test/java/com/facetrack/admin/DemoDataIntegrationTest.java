package com.facetrack.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.facetrack.IntegrationTestBase;

@ActiveProfiles("demo")
@TestPropertySource(properties = {"facetrack.demo.presenter-code=P1", "facetrack.demo.presenter-name=Presenter",
        "facetrack.demo.presenter-email=presenter@test.local"})
@DirtiesContext // stops the demo scheduler before other test classes run
class DemoDataIntegrationTest extends IntegrationTestBase {
    @Autowired DemoDataSeeder seeder;
    @Autowired DemoLiveSession live;

    @Test
    void seedsHistoryAndKeepsOneSessionOpen() throws Exception {
        seeder.run(new DefaultApplicationArguments());
        seeder.run(new DefaultApplicationArguments()); // second start must not add anything
        assertThat(count("SELECT count(*) FROM students")).isEqualTo(25);
        assertThat(count("SELECT count(*) FROM attendance_sessions")).isBetween(80, 88);
        assertThat(count("SELECT count(*) FROM attendance_sessions WHERE status = 'OPEN' OR ends_at > now()")).isZero();

        live.onStart();
        live.renew();
        String presenter = login("presenter@test.local", DemoDataSeeder.DEMO_PASSWORD);
        getAs("/api/v1/students/me/sessions", presenter).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].title").value(DemoLiveSession.TITLE))
                .andExpect(jsonPath("$[0].alreadyRecorded").value(false));
        getAs("/api/v1/auth/me", presenter).andExpect(jsonPath("$.photoUploadAllowed").value(true)); // ready-made demo photos
        getAs("/api/v1/students/me/attendance", presenter)
                .andExpect(jsonPath("$.present", greaterThan(50)))
                .andExpect(jsonPath("$.absent", greaterThan(0)))
                .andExpect(jsonPath("$.pending").value(1)) // the open session
                .andExpect(jsonPath("$.sessions[1].title", startsWith("Lecture ")));

        // Closed by hand: stays closed while the backend runs, reopened by a restart
        jdbc.update("UPDATE attendance_sessions SET status = 'CLOSED', closed_at = now() WHERE status = 'OPEN'");
        live.renew();
        getAs("/api/v1/students/me/sessions", presenter).andExpect(jsonPath("$", hasSize(0)));
        live.onStart();
        getAs("/api/v1/students/me/sessions", presenter).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void leavesAnExistingDatabaseAlone() throws Exception {
        fixture();
        seeder.run(new DefaultApplicationArguments());
        live.onStart();
        assertThat(count("SELECT count(*) FROM students")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM attendance_sessions")).isZero();
    }
}
