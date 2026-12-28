package com.facetrack.report;

import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.academics.*;
import com.facetrack.attendance.AttendanceRecord;
import com.facetrack.attendance.AttendanceRecordRepository;
import com.facetrack.attendance.AttendanceStatus;
import com.facetrack.auth.AuthUser;
import com.facetrack.common.ApiException;
import com.facetrack.people.Faculty;
import com.facetrack.people.Student;
import com.facetrack.people.StudentRepository;
import com.facetrack.report.ReportDtos.*;
import com.facetrack.session.AccessGuard;
import com.facetrack.session.AttendanceSession;
import com.facetrack.session.AttendanceSessionRepository;

/**
 * Read-only reporting. A session counts toward a student's totals once it can no longer accept
 * attendance (closed or past its end). An unmarked student in such a session is ABSENT, unless they were not in
 * the class when it ended (joined later, or had left): then it does not count for them.
 */
@Service
public class ReportService {
    static final int MAX_RANGE_DAYS = 366;

    private final AccessGuard guard;
    private final ClassSectionRepository sections;
    private final EnrollmentRepository enrollments;
    private final AttendanceSessionRepository sessions;
    private final AttendanceRecordRepository records;
    private final StudentRepository students;
    private final Clock clock;

    public ReportService(AccessGuard guard, ClassSectionRepository sections, EnrollmentRepository enrollments,
                         AttendanceSessionRepository sessions, AttendanceRecordRepository records,
                         StudentRepository students, Clock clock) {
        this.guard = guard;
        this.sections = sections;
        this.enrollments = enrollments;
        this.sessions = sessions;
        this.records = records;
        this.students = students;
        this.clock = clock;
    }

    /** Students see only their own records: the student is taken from the token, never a parameter. */
    @Transactional(readOnly = true)
    public MyAttendanceResponse myAttendance(AuthUser user, LocalDate from, LocalDate to) {
        Student me = guard.activeStudent(user);
        Range range = range(from, to);
        List<ClassSection> mine = sections.findAllEnrollmentsOf(me.getId()); // classes the student left keep their history
        Map<Long, ClassSection> byId = mine.stream().collect(Collectors.toMap(ClassSection::getId, Function.identity()));
        List<AttendanceSession> list = byId.isEmpty() ? List.of() : sessions.findInSectionsBetween(byId.keySet(), range.start(), range.end());
        Map<Long, AttendanceRecord> recs = list.isEmpty() ? Map.of() : records.findByStudentIdAndSessionIdIn(me.getId(),
                list.stream().map(AttendanceSession::getId).toList()).stream()
                .collect(Collectors.toMap(AttendanceRecord::getSessionId, Function.identity()));
        Map<Long, Enrollment> enrollmentBySection = enrollments.findByStudentId(me.getId()).stream()
                .collect(Collectors.toMap(Enrollment::getClassSectionId, Function.identity()));
        Instant now = clock.instant();
        List<MyAttendanceRow> rows = list.stream()
                .filter(s -> recs.containsKey(s.getId()) || enrollmentBySection.get(s.getClassSectionId()).memberAt(s.finishedAt()))
                .map(s -> {
            AttendanceRecord r = recs.get(s.getId());
            String status = r != null ? r.getStatus().name() : counted(s, now) ? "ABSENT" : "PENDING";
            return new MyAttendanceRow(s.getId(), byId.get(s.getClassSectionId()).label(), s.getTitle(), s.getStartsAt(),
                    s.getEndsAt(), status, r == null ? null : r.getMethod(), r == null ? null : r.getMarkedAt());
        }).sorted(Comparator.comparing(MyAttendanceRow::startsAt).reversed()).toList();
        return new MyAttendanceResponse(range.from(), range.to(),
                rows.stream().filter(r -> r.status().equals("PRESENT")).count(),
                rows.stream().filter(r -> r.status().equals("ABSENT")).count(),
                rows.stream().filter(r -> r.status().equals("PENDING")).count(), rows);
    }

    /** Sessions currently accepting attendance in the student's classes. */
    @Transactional(readOnly = true)
    public List<EligibleSession> mySessions(AuthUser user) {
        Student me = guard.activeStudent(user);
        Map<Long, ClassSection> byId = sections.findActiveEnrollmentsOf(me.getId()).stream()
                .collect(Collectors.toMap(ClassSection::getId, Function.identity()));
        if (byId.isEmpty()) return List.of();
        List<AttendanceSession> open = sessions.findAcceptingIn(byId.keySet(), clock.instant());
        Set<Long> recorded = open.isEmpty() ? Set.of() : records.findByStudentIdAndSessionIdIn(me.getId(),
                open.stream().map(AttendanceSession::getId).toList()).stream().map(AttendanceRecord::getSessionId).collect(Collectors.toSet());
        return open.stream().map(s -> new EligibleSession(s.getId(), byId.get(s.getClassSectionId()).label(), s.getTitle(),
                s.getStartsAt(), s.getEndsAt(), recorded.contains(s.getId()))).toList();
    }

    @Transactional(readOnly = true)
    public List<ClassSummary> myClasses(AuthUser user) {
        Faculty f = guard.activeFaculty(user);
        return sections.findAssignedTo(f.getId()).stream().map(s -> new ClassSummary(s.getId(), s.getCourse().getCode(),
                s.getCourse().getTitle(), s.getSectionName(), s.getAcademicTerm(),
                enrollments.countByClassSectionIdAndStatus(s.getId(), EnrollmentStatus.ACTIVE))).toList();
    }

    @Transactional(readOnly = true)
    public ClassReportResponse classReport(Long classSectionId, AuthUser user, LocalDate from, LocalDate to) {
        ClassSection section = sections.findById(classSectionId).orElseThrow(() -> ApiException.notFound("Class section"));
        guard.requireClassReader(user, classSectionId);
        Range range = range(from, to);
        Instant now = clock.instant();
        List<AttendanceSession> counted = sessions.findInSectionsBetween(List.of(classSectionId), range.start(), range.end())
                .stream().filter(s -> counted(s, now)).toList();
        Map<Long, Map<Long, AttendanceStatus>> byStudent = new HashMap<>();
        if (!counted.isEmpty()) {
            for (AttendanceRecord r : records.findBySessionIdIn(counted.stream().map(AttendanceSession::getId).toList()))
                byStudent.computeIfAbsent(r.getStudentId(), k -> new HashMap<>()).put(r.getSessionId(), r.getStatus());
        }
        Map<Long, Enrollment> enrolled = enrollments.findByClassSectionIdOrderById(classSectionId)
                .stream().collect(Collectors.toMap(Enrollment::getStudentId, Function.identity()));
        List<StudentSummaryRow> rows = students.findAllById(enrolled.keySet()).stream()
                .sorted(Comparator.comparing(Student::getStudentCode))
                .map(s -> {
                    Map<Long, AttendanceStatus> mine = byStudent.getOrDefault(s.getId(), Map.of());
                    long present = mine.values().stream().filter(v -> v == AttendanceStatus.PRESENT).count();
                    long total = counted.stream()
                            .filter(c -> mine.containsKey(c.getId()) || enrolled.get(s.getId()).memberAt(c.finishedAt())).count();
                    Double rate = total == 0 ? null : Math.round(present * 1000.0 / total) / 10.0;
                    return new StudentSummaryRow(s.getId(), s.getStudentCode(), s.getDisplayName(), total, present, total - present, rate,
                            enrolled.get(s.getId()).getStatus());
                })
                // Someone who left is listed only if sessions in this period count for them
                .filter(r -> r.enrollmentStatus() == EnrollmentStatus.ACTIVE || r.sessionsCounted() > 0).toList();
        return new ClassReportResponse(classSectionId, section.label(), range.from(), range.to(), counted.size(), rows);
    }

    static String toCsv(ClassReportResponse report) {
        StringBuilder sb = new StringBuilder("student_code,student_name,sessions_counted,present,absent,attendance_rate_percent,enrollment\n");
        for (StudentSummaryRow r : report.students()) {
            sb.append(csv(r.studentCode())).append(',').append(csv(r.studentName())).append(',')
              .append(r.sessionsCounted()).append(',').append(r.present()).append(',').append(r.absent()).append(',')
              .append(r.attendanceRate() == null ? "" : r.attendanceRate()).append(',')
              .append(r.enrollmentStatus()).append('\n');
        }
        return sb.toString();
    }

    private static String csv(String v) {
        // quote, escape quotes, and neutralise spreadsheet formula injection
        String safe = v.matches("^[=+\\-@].*") ? "'" + v : v;
        return '"' + safe.replace("\"", "\"\"") + '"';
    }

    private static boolean counted(AttendanceSession s, Instant now) {
        return !s.acceptsAttendanceAt(now) && !s.getStartsAt().isAfter(now);
    }

    record Range(LocalDate from, LocalDate to, Instant start, Instant end) {}

    private Range range(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(clock);
        LocalDate t = to == null ? today : to;
        LocalDate f = from == null ? t.minusDays(90) : from;
        if (f.isAfter(t)) throw ApiException.badRequest("INVALID_DATE_RANGE", "from must not be after to");
        if (Duration.between(f.atStartOfDay(), t.atStartOfDay()).toDays() > MAX_RANGE_DAYS)
            throw ApiException.badRequest("INVALID_DATE_RANGE", "Date range cannot exceed 366 days");
        // Dates are interpreted in UTC (documented limitation).
        return new Range(f, t, f.atStartOfDay(ZoneOffset.UTC).toInstant(), t.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
    }
}
