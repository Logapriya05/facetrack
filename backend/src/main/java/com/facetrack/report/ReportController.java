package com.facetrack.report;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import com.facetrack.auth.AuthUser;
import com.facetrack.report.ReportDtos.*;

@RestController
@RequestMapping("/api/v1")
public class ReportController {
    private final ReportService reports;

    public ReportController(ReportService reports) { this.reports = reports; }

    @GetMapping("/students/me/attendance")
    public MyAttendanceResponse myAttendance(Authentication auth,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.myAttendance(AuthUser.from(auth), from, to);
    }

    @GetMapping("/students/me/sessions")
    public List<EligibleSession> mySessions(Authentication auth) {
        return reports.mySessions(AuthUser.from(auth));
    }

    @GetMapping("/faculty/me/classes")
    public List<ClassSummary> myClasses(Authentication auth) {
        return reports.myClasses(AuthUser.from(auth));
    }

    @GetMapping("/classes/{classId}/attendance-report")
    public ResponseEntity<?> classReport(@PathVariable Long classId, Authentication auth,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(defaultValue = "json") String format) {
        ClassReportResponse report = reports.classReport(classId, AuthUser.from(auth), from, to);
        if ("csv".equalsIgnoreCase(format)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"class-" + classId + "-attendance.csv\"")
                    .contentType(new MediaType("text", "csv"))
                    .body(ReportService.toCsv(report));
        }
        return ResponseEntity.ok(report);
    }
}
