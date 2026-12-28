package com.facetrack.attendance;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.facetrack.attendance.AttendanceDtos.*;
import com.facetrack.auth.AuthUser;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/attendance-sessions/{sessionId}")
public class AttendanceController {
    private final AttendanceService attendance;

    public AttendanceController(AttendanceService attendance) { this.attendance = attendance; }

    /** Authenticated capture: the image is processed in memory and never stored. source: "camera" or "upload". */
    @PostMapping(value = "/recognition-check", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AttendanceDecisionResponse recognitionCheck(@PathVariable Long sessionId, @RequestPart("image") MultipartFile image,
                                                       @RequestParam(defaultValue = "upload") String source,
                                                       Authentication auth) throws IOException {
        return attendance.recognitionCheck(sessionId, image.getBytes(), image.getContentType(), "camera".equals(source), AuthUser.from(auth));
    }

    @PostMapping("/manual-attendance")
    public AttendanceDecisionResponse manual(@PathVariable Long sessionId, @Valid @RequestBody ManualAttendanceRequest req,
                                             Authentication auth) {
        return attendance.manual(sessionId, req, AuthUser.from(auth));
    }

    /** Takes an entry out of the review queue without marking anyone. The attempt stays stored. */
    @PostMapping("/reviews/{recognitionResultId}/dismiss")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void dismissReview(@PathVariable Long sessionId, @PathVariable Long recognitionResultId, Authentication auth) {
        attendance.dismissReview(sessionId, recognitionResultId, AuthUser.from(auth));
    }

    @GetMapping("/records")
    public SessionRecordsResponse records(@PathVariable Long sessionId, Authentication auth) {
        return attendance.sessionRecords(sessionId, AuthUser.from(auth));
    }
}
