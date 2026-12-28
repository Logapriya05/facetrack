package com.facetrack.report;

import com.facetrack.academics.EnrollmentStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.facetrack.attendance.AttendanceMethod;

public final class ReportDtos {
    private ReportDtos() {}

    public record MyAttendanceRow(Long sessionId, String classLabel, String title, Instant startsAt, Instant endsAt,
                                  String status, AttendanceMethod method, Instant markedAt) {}

    public record MyAttendanceResponse(LocalDate from, LocalDate to, long present, long absent, long pending,
                                       List<MyAttendanceRow> sessions) {}

    public record EligibleSession(Long sessionId, String classLabel, String title, Instant startsAt, Instant endsAt,
                                  boolean alreadyRecorded) {}

    public record ClassSummary(Long classSectionId, String courseCode, String courseTitle, String sectionName,
                               String academicTerm, long activeEnrollments) {}

    public record StudentSummaryRow(Long studentId, String studentCode, String studentName,
                                    long sessionsCounted, long present, long absent, Double attendanceRate,
                                    EnrollmentStatus enrollmentStatus) {}

    public record ClassReportResponse(Long classSectionId, String classLabel, LocalDate from, LocalDate to,
                                      long sessionsCounted, List<StudentSummaryRow> students) {}
}
