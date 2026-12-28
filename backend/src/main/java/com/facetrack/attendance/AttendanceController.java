package com.facetrack.attendance;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.facetrack.attendance.AttendanceDtos.*;
import com.facetrack.auth.AuthUser;
import com.facetrack.common.PublicDemo;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/attendance-sessions/{sessionId}")
public class AttendanceController {
    private final AttendanceService attendance;
    private final PublicDemo demo;

    public AttendanceController(AttendanceService attendance, PublicDemo demo) {
        this.attendance = attendance;
        this.demo = demo;
    }

    /** Authenticated capture: the image is processed in memory and never stored. source: "camera" or "upload". */
    @PostMapping(value = "/recognition-check", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AttendanceDecisionResponse recognitionCheck(@PathVariable Long sessionId, @RequestPart("image") MultipartFile image,
                                                       @RequestParam(defaultValue = "upload") String source,
                                                       Authentication auth) throws IOException {
        byte[] photo = image.getBytes();
        demo.requireSamplePhoto(photo);
        return attendance.recognitionCheck(sessionId, photo, image.getContentType(), "camera".equals(source), AuthUser.from(auth));
    }

    @PostMapping("/manual-attendance")
    public AttendanceDecisionResponse manual(@PathVariable Long sessionId, @Valid @RequestBody ManualAttendanceRequest req,
                                             Authentication auth) {
        ManualAttendanceRequest shown = new ManualAttendanceRequest(req.studentId(), req.status(),
                demo.text(req.reason(), "Marked by a demo visitor"), req.recognitionResultId());
        return attendance.manual(sessionId, shown, AuthUser.from(auth));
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
