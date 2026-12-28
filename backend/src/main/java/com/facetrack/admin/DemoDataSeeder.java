package com.facetrack.admin;

import java.sql.Timestamp;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.academics.*;
import com.facetrack.auth.Role;
import com.facetrack.auth.User;
import com.facetrack.auth.UserRepository;
import com.facetrack.people.*;
import com.facetrack.session.AttendanceSession;
import com.facetrack.session.AttendanceSessionRepository;

/**
 * Local demo data, only with SPRING_PROFILES_ACTIVE=demo and only into an empty database: one semester of classes,
 * fictional students (codes start with DEMO) and about ten weeks of attendance history.
 * The history is generated, not produced by face recognition, so its rows have no recognition_results entry.
 * The demo password is public and must never be used outside local demos.
 */
@Component
@Profile("demo")
@Order(2)
class DemoDataSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);
    static final String DEMO_PASSWORD = "demo-password-123";
    static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Kolkata");
    static final int HISTORY_WEEKS = 10;

    /** firstDay/secondDay: the two weekly lectures. */
    private record DemoCourse(String code, String title, int faculty, DayOfWeek firstDay, DayOfWeek secondDay,
                              LocalTime start, List<String> topics) {}

    private static final String[][] FACULTY = {
            {"faculty@facetrack.local", "Dr. Kavitha Raman"},
            {"faculty2@facetrack.local", "Dr. Suresh Iyer"},
            {"faculty3@facetrack.local", "Prof. Anitha George"}};

    private static final List<DemoCourse> COURSES = List.of(
            new DemoCourse("CS301", "Database Systems", 0, DayOfWeek.MONDAY, DayOfWeek.THURSDAY, LocalTime.of(9, 0), List.of(
                    "Introduction to DBMS", "ER modelling", "Relational model", "Relational algebra", "SQL basics", "SQL joins",
                    "Subqueries and views", "Constraints and triggers", "Functional dependencies", "Normalisation: 1NF to 3NF",
                    "BCNF", "File organisation", "Indexing", "B+ trees", "Query processing", "Query optimisation",
                    "Transactions", "Concurrency control", "Recovery", "NoSQL overview", "Revision")),
            new DemoCourse("CS302", "Operating Systems", 1, DayOfWeek.TUESDAY, DayOfWeek.FRIDAY, LocalTime.of(10, 0), List.of(
                    "OS structure", "System calls", "Processes", "Threads", "CPU scheduling", "Scheduling algorithms",
                    "Process synchronisation", "Semaphores", "Monitors", "Deadlocks", "Deadlock avoidance", "Main memory",
                    "Paging", "Segmentation", "Virtual memory", "Page replacement", "File systems", "Disk scheduling",
                    "I/O systems", "Protection and security", "Revision")),
            new DemoCourse("CS303", "Computer Networks", 2, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, LocalTime.of(11, 15), List.of(
                    "Network models", "Physical layer", "Data link layer", "Error detection", "Flow control", "Ethernet",
                    "Switching and VLANs", "IPv4 addressing", "Subnetting", "IPv6", "Routing algorithms", "OSPF and BGP",
                    "UDP", "TCP connections", "TCP congestion control", "DNS", "HTTP", "Email protocols",
                    "Network security", "Wireless networks", "Revision")),
            new DemoCourse("CS304", "Machine Learning", 0, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY, LocalTime.of(14, 0), List.of(
                    "What is machine learning", "Linear regression", "Gradient descent", "Logistic regression", "Regularisation",
                    "Decision trees", "Random forests", "Nearest neighbours", "Naive Bayes", "Support vector machines",
                    "Model evaluation", "Cross-validation", "Clustering", "PCA", "Neural networks", "Backpropagation",
                    "Convolutional networks", "Face recognition with LBPH", "Bias and fairness", "Project reviews", "Revision")));

    private static final String[] STUDENTS = {
            "Aarav Menon", "Aditi Rao", "Akash Pillai", "Ananya Nair", "Arjun Reddy", "Bhavana Krishnan", "Deepak Varma",
            "Divya Shankar", "Farhan Ali", "Gayathri Mohan", "Harish Babu", "Ishita Sen", "Karthik Subramanian", "Lavanya Prasad",
            "Manoj Kumar", "Meera Joseph", "Nikhil Desai", "Pooja Hegde", "Rahul Bhat", "Sandhya Murthy", "Sanjay Gupta",
            "Sneha Kulkarni", "Varun Chandra", "Yamini Das"};

    private final UserRepository users;
    private final StudentRepository students;
    private final FacultyRepository faculty;
    private final CourseRepository courses;
    private final ClassSectionRepository sections;
    private final EnrollmentRepository enrollments;
    private final FacultyAssignmentRepository assignments;
    private final AttendanceSessionRepository sessions;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final Clock clock;
    private final String presenterCode;
    private final String presenterName;
    private final String presenterEmail;

    DemoDataSeeder(UserRepository users, StudentRepository students, FacultyRepository faculty, CourseRepository courses,
                   ClassSectionRepository sections, EnrollmentRepository enrollments, FacultyAssignmentRepository assignments,
                   AttendanceSessionRepository sessions, JdbcTemplate jdbc, PasswordEncoder encoder, Clock clock,
                   @Value("${facetrack.demo.presenter-code:}") String presenterCode,
                   @Value("${facetrack.demo.presenter-name:}") String presenterName,
                   @Value("${facetrack.demo.presenter-email:}") String presenterEmail) {
        this.users = users;
        this.students = students;
        this.faculty = faculty;
        this.courses = courses;
        this.sections = sections;
        this.enrollments = enrollments;
        this.assignments = assignments;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.clock = clock;
        this.presenterCode = presenterCode.trim();
        this.presenterName = presenterName.trim();
        this.presenterEmail = presenterEmail.trim();
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (courses.count() > 0) return;
        String hash = encoder.encode(DEMO_PASSWORD);
        Random random = new Random(301); // fixed seed: the same demo every time

        List<Faculty> teachers = new ArrayList<>();
        for (String[] f : FACULTY)
            teachers.add(faculty.save(new Faculty(users.save(new User(f[0], hash, Role.FACULTY)).getId(), f[1])));

        List<Student> enrolled = new ArrayList<>();
        List<Double> attendanceRates = new ArrayList<>();
        for (int i = 0; i < STUDENTS.length; i++) {
            int number = 1001 + i;
            enrolled.add(student("DEMO" + number, STUDENTS[i], "student" + number + "@facetrack.local", hash));
            // Most students attend 75-97% of lectures; every eighth one is short of attendance.
            attendanceRates.add(i % 8 == 6 ? 0.55 + random.nextDouble() * 0.12 : 0.75 + random.nextDouble() * 0.22);
        }
        if (!presenterCode.isEmpty() && !presenterName.isEmpty() && !presenterEmail.isEmpty()) {
            enrolled.add(student(presenterCode, presenterName, presenterEmail, hash));
            attendanceRates.add(0.9);
        }

        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, CAMPUS_ZONE);
        LocalDate firstMonday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(HISTORY_WEEKS);
        // Indian academic calendar: July-December is the odd semester.
        String term = today.getYear() + (today.getMonthValue() >= 7 ? "-ODD" : "-EVEN");
        int sessionCount = 0;
        for (DemoCourse c : COURSES) {
            Faculty teacher = teachers.get(c.faculty());
            ClassSection section = sections.save(new ClassSection(courses.save(new Course(c.code(), c.title())), "A", term));
            assignments.save(new FacultyAssignment(teacher.getId(), section.getId()));
            for (Student s : enrolled) enrollments.save(new Enrollment(s.getId(), section.getId(), Instant.EPOCH));

            int lecture = 0;
            for (LocalDate day = firstMonday; !day.isAfter(today); day = day.plusDays(1)) {
                if (day.getDayOfWeek() != c.firstDay() && day.getDayOfWeek() != c.secondDay()) continue;
                Instant start = day.atTime(c.start()).atZone(CAMPUS_ZONE).toInstant();
                Instant end = start.plus(Duration.ofMinutes(50));
                if (end.isAfter(now)) break;
                String title = "Lecture " + (lecture + 1) + ": " + c.topics().get(lecture % c.topics().size());
                lecture++;
                AttendanceSession s = new AttendanceSession(section.getId(), teacher.getId(), title, start, end, start);
                s.close(end);
                markAttendance(sessions.saveAndFlush(s), enrolled, attendanceRates, teacher.getUserId(), random);
                sessionCount++;
            }
        }
        log.info("Demo data seeded: {} students, {} classes, {} past sessions", enrolled.size(), COURSES.size(), sessionCount);
    }

    private Student student(String code, String name, String email, String hash) {
        return students.save(new Student(users.save(new User(email, hash, Role.STUDENT)).getId(), code, name));
    }

    /** Absent students get no row, as in real use: reports count an unmarked student in a closed session as absent. */
    private void markAttendance(AttendanceSession session, List<Student> enrolled, List<Double> rates, Long teacherUserId, Random random) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < enrolled.size(); i++) {
            if (random.nextDouble() >= rates.get(i)) continue;
            boolean manual = random.nextInt(12) == 0;
            Instant markedAt = session.getStartsAt().plusSeconds(30 + random.nextInt(480));
            rows.add(new Object[]{session.getId(), enrolled.get(i).getId(), Timestamp.from(markedAt),
                    manual ? "MANUAL" : "RECOGNITION", manual ? teacherUserId : enrolled.get(i).getUserId()});
        }
        jdbc.batchUpdate("INSERT INTO attendance_records (session_id, student_id, status, marked_at, method, marked_by) "
                + "VALUES (?, ?, 'PRESENT', ?, ?, ?)", rows);
    }
}
