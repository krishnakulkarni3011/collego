package com.collego.service;

import com.collego.dto.*;
import com.collego.entity.*;
import com.collego.exception.BadRequestException;
import com.collego.exception.ConflictException;
import com.collego.exception.ResourceNotFoundException;
import com.collego.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
@SuppressWarnings("null")
public class AdminPortalService {

    private final UserRepository userRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final FacultyProfileRepository facultyProfileRepository;
    private final DepartmentRepository departmentRepository;
    private final CourseRepository courseRepository;
    private final SectionRepository sectionRepository;
    private final EnrollmentRepository enrollmentRepository;
    private final AttendanceRepository attendanceRepository;
    private final SemesterMarksRepository semesterMarksRepository;
    private final QuestionPaperRepository questionPaperRepository;
    private final NotificationRepository notificationRepository;
    private final BroadcastRepository broadcastRepository;
    // Question papers are published immediately by faculty; no admin approval step.
    private final PlacementNoticeRepository placementNoticeRepository;
    private final AuditService auditService;
    private final PasswordEncoder passwordEncoder;
    private final UserService userService;
    private final BroadcastAttachmentService broadcastAttachmentService;

    /** Phase 8 — S3 bucket name for DB backups (blank = local dev, skip S3 upload) */
    @Value("${collego.aws.s3-backup-bucket:}")
    private String s3BackupBucket;

    /** Phase 8 — EC2 instance ID for SSM Run Command pg_dump (blank = skip) */
    @Value("${collego.aws.ec2-instance-id:}")
    private String ec2InstanceId;

    // ==================== User Edit ====================

    @Transactional
    public UserResponse updateUser(Long userId, UpdateUserRequest request, String adminEmail, String ipAddress) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));

        if (user.getRole() == Role.ADMIN) {
            throw new BadRequestException("Cannot edit ADMIN accounts.");
        }

        if (request.getFirstName() != null && !request.getFirstName().isBlank()) {
            user.setFirstName(request.getFirstName());
        }
        if (request.getLastName() != null && !request.getLastName().isBlank()) {
            user.setLastName(request.getLastName());
        }
        if (request.getEmail() != null && !request.getEmail().isBlank()) {
            if (!request.getEmail().equals(user.getEmail()) && userRepository.existsByEmailAndIsActiveTrue(request.getEmail())) {
                throw new ConflictException("Email already in use: " + request.getEmail());
            }
            user.setEmail(request.getEmail());
        }
        userRepository.save(user);

        Department department = null;
        if (request.getDepartmentId() != null) {
            department = departmentRepository.findById(request.getDepartmentId())
                    .orElseThrow(() -> new ResourceNotFoundException("Department not found: " + request.getDepartmentId()));
        }

        if (user.getRole() == Role.STUDENT) {
            final Department dept = department;
            studentProfileRepository.findByUserId(userId).ifPresent(p -> {
                if (dept != null) p.setDepartment(dept);
                if (request.getEnrollmentNumber() != null) p.setEnrollmentNumber(request.getEnrollmentNumber());
                if (request.getSemester() != null) p.setSemester(request.getSemester());
                if (request.getSection() != null) p.setSection(request.getSection());
                if (request.getAdmissionYear() != null) p.setAdmissionYear(request.getAdmissionYear());
                studentProfileRepository.save(p);
            });
        } else if (user.getRole() == Role.FACULTY) {
            final Department dept = department;
            facultyProfileRepository.findByUserId(userId).ifPresent(p -> {
                if (dept != null) p.setDepartment(dept);
                if (request.getEmployeeId() != null) p.setEmployeeId(request.getEmployeeId());
                if (request.getDesignation() != null) p.setDesignation(request.getDesignation());
                // Moving an existing HoD to another department must not leave two
                // HoDs behind when the caller does not explicitly send isHod.
                if (request.getIsHod() == null && Boolean.TRUE.equals(p.getIsHod()) && p.getDepartment() != null) {
                    userService.demoteCurrentHod(p.getDepartment().getId(), p.getId());
                }
                if (request.getIsHod() != null) {
                    if (request.getIsHod()) {
                        Department target = dept != null ? dept : p.getDepartment();
                        if (target == null) {
                            throw new BadRequestException("Select a department before assigning the Head of Department role.");
                        }
                        userService.demoteCurrentHod(target.getId(), p.getId());
                        p.setIsHod(true);
                    } else {
                        p.setIsHod(false);
                    }
                }
                facultyProfileRepository.save(p);
            });
        }

        auditService.log(null, adminEmail, "USER_UPDATED", "User", userId,
                "Updated user: " + user.getEmail(), ipAddress);

        return buildUserResponse(user);
    }

    // ==================== CSV Bulk Import ====================

    @Transactional
    public BulkImportResponse bulkImportUsers(MultipartFile file, String forcedRole,
                                              Long departmentId, Integer year,
                                              String adminEmail, String ipAddress) {
        List<String> errors = new ArrayList<>();
        int success = 0;
        int total = 0;

        String roleFilter = forcedRole == null || forcedRole.isBlank()
                ? null : forcedRole.trim().toUpperCase(Locale.ROOT);
        if (roleFilter != null && !roleFilter.equals("STUDENT") && !roleFilter.equals("FACULTY")) {
            throw new BadRequestException("Bulk import role must be STUDENT or FACULTY");
        }
        if (roleFilter != null && departmentId == null) {
            throw new BadRequestException("Department is required for bulk import");
        }
        if ("STUDENT".equals(roleFilter) && (year == null || year < 1 || year > 4)) {
            throw new BadRequestException("Year must be between 1 and 4 for student bulk import");
        }

        Department fixedDepartment = null;
        if (departmentId != null) {
            fixedDepartment = departmentRepository.findById(departmentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Department not found: " + departmentId));
        }

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream()))) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                throw new BadRequestException("CSV file is empty");
            }

            Map<String, Integer> columns = new HashMap<>();
            String[] headers = headerLine.split(",", -1);
            for (int i = 0; i < headers.length; i++) {
                String key = normalizeHeader(headers[i]);
                if (!key.isEmpty()) {
                    columns.put(key, i);
                }
            }

            if (roleFilter != null) {
                List<String> required = new ArrayList<>(List.of("firstname", "lastname", "email"));
                required.add("password");
                if ("STUDENT".equals(roleFilter)) {
                    required.addAll(List.of("usn", "section"));
                } else {
                    required.addAll(List.of("employeeid", "designation"));
                }
                for (String column : required) {
                    if (!hasColumn(columns, column, "password".equals(column) ? "temporarypassword" : column)) {
                        throw new BadRequestException("Missing required CSV column: " + column);
                    }
                }
            }

            String line;
            int lineNum = 1;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (line.trim().isEmpty()) {
                    continue;
                }
                total++;
                try {
                    String[] parts = line.split(",", -1);

                    String roleName = roleFilter != null
                            ? roleFilter
                            : cell(parts, columns, "role").trim().toUpperCase(Locale.ROOT);
                    if (roleName.isEmpty()) {
                        errors.add("Line " + lineNum + ": Role is missing");
                        continue;
                    }
                    Role role;
                    try {
                        role = Role.valueOf(roleName);
                    } catch (IllegalArgumentException e) {
                        errors.add("Line " + lineNum + ": Invalid role: " + roleName);
                        continue;
                    }
                    if (role == Role.ADMIN) {
                        errors.add("Line " + lineNum + ": Cannot bulk-create ADMIN accounts");
                        continue;
                    }

                    String email = cell(parts, columns, "email").trim();
                    String password = firstNonEmpty(
                            cell(parts, columns, "temporarypassword").trim(),
                            cell(parts, columns, "password").trim());
                    String firstName = cell(parts, columns, "firstname").trim();
                    String lastName = cell(parts, columns, "lastname").trim();

                    if (email.isEmpty() || password.isEmpty() || firstName.isEmpty() || lastName.isEmpty()) {
                        errors.add("Line " + lineNum + ": firstName, lastName, email and password are required");
                        continue;
                    }
                    if (userRepository.existsByEmailAndIsActiveTrue(email)) {
                        errors.add("Line " + lineNum + ": Active email already exists: " + email);
                        continue;
                    }

                    Department department = fixedDepartment;
                    if (department == null) {
                        String deptCode = cell(parts, columns, "departmentcode").trim();
                        if (!deptCode.isEmpty()) {
                            department = departmentRepository.findByCode(deptCode).orElse(null);
                            if (department == null) {
                                errors.add("Line " + lineNum + ": Department not found: " + deptCode
                                        + " (user created without department)");
                            }
                        }
                    }

                    User user = User.builder()
                            .email(email)
                            .passwordHash(passwordEncoder.encode(password))
                            .firstName(firstName)
                            .lastName(lastName)
                            .role(role)
                            .isActive(true)
                            .build();
                    user = userRepository.save(user);

                    if (role == Role.STUDENT) {
                        String usn = firstNonEmpty(cell(parts, columns, "usn").trim(),
                                cell(parts, columns, "enrollmentnumber").trim());
                        String section = cell(parts, columns, "section").trim();
                        Integer semester = year != null ? year * 2 - 1 : parseInt(cell(parts, columns, "semester"));
                        Integer admissionYear = year != null
                                ? LocalDate.now().getYear() - (year - 1)
                                : parseInt(cell(parts, columns, "admissionyear"));

                        StudentProfile profile = StudentProfile.builder()
                                .user(user)
                                .department(department)
                                .enrollmentNumber(usn)
                                .section(section)
                                .semester(semester)
                                .admissionYear(admissionYear)
                                .build();
                        studentProfileRepository.save(profile);
                    } else {
                        FacultyProfile profile = FacultyProfile.builder()
                                .user(user)
                                .department(department)
                                .employeeId(cell(parts, columns, "employeeid").trim())
                                .designation(cell(parts, columns, "designation").trim())
                                .isHod(false)
                                .build();
                        facultyProfileRepository.save(profile);
                    }

                    success++;
                } catch (Exception e) {
                    errors.add("Line " + lineNum + ": " + e.getMessage());
                }
            }
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            throw new BadRequestException("Failed to parse CSV: " + e.getMessage());
        }

        auditService.log(null, adminEmail, "BULK_IMPORT", null, null,
                "Bulk imported " + success + "/" + total + " users", ipAddress);
        log.info("Admin {} bulk imported {}/{} users", adminEmail, success, total);

        return BulkImportResponse.builder()
                .totalProcessed(total)
                .successCount(success)
                .failureCount(errors.size())
                .errors(errors)
                .build();
    }

    private String normalizeHeader(String value) {
        if (value == null) return "";
        return value.replace("\uFEFF", "")
                .trim()
                .toLowerCase(Locale.ROOT)
                .replace("_", "")
                .replace("-", "")
                .replace(" ", "");
    }

    private boolean hasColumn(Map<String, Integer> columns, String... names) {
        for (String name : names) {
            if (columns.containsKey(normalizeHeader(name))) return true;
        }
        return false;
    }

    private String cell(String[] parts, Map<String, Integer> columns, String name) {
        Integer index = columns.get(normalizeHeader(name));
        if (index == null || index >= parts.length) return "";
        return parts[index] == null ? "" : parts[index].trim();
    }

    private String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return "";
    }

    private Integer parseInt(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ==================== System Overview ====================

    public SystemOverviewResponse getSystemOverview() {
        long totalStudents = userRepository.findByRole(Role.STUDENT).size();
        long totalFaculty = userRepository.findByRole(Role.FACULTY).size();
        long totalDepartments = departmentRepository.count();
        long totalCourses = courseRepository.count();
        long totalSections = sectionRepository.count();
        long totalEnrollments = enrollmentRepository.countByStatus(com.collego.entity.EnrollmentStatus.ACTIVE);
        long pendingQPs = questionPaperRepository.countByStatus("PENDING");

        // Overall attendance
        double overallAttendance = calculateOverallAttendance();

        // Overall pass %
        double overallPass = calculateOverallPassPercentage();

        return SystemOverviewResponse.builder()
                .totalStudents(totalStudents)
                .totalFaculty(totalFaculty)
                .totalDepartments(totalDepartments)
                .totalCourses(totalCourses)
                .totalSections(totalSections)
                .totalEnrollments(totalEnrollments)
                .pendingQuestionPapers(pendingQPs)
                .overallAverageAttendance(overallAttendance)
                .overallPassPercentage(overallPass)
                .build();
    }

    // ==================== Dashboard Insights (Phase 10) ====================

    /**
     * Aggregated, real-data payload powering the redesigned Admin overview:
     * ranked top performers, the latest distinct notices and the next placement events.
     */
    public AdminDashboardInsightsResponse getDashboardInsights(String adminEmail) {
        return AdminDashboardInsightsResponse.builder()
                .topPerformers(buildTopPerformers(5))
                .recentNotices(buildRecentNotices(5, adminEmail))
                .upcomingEvents(buildUpcomingEvents(6))
                .build();
    }

    private List<AdminDashboardInsightsResponse.TopPerformer> buildTopPerformers(int limit) {
        List<Map.Entry<StudentProfile, Double>> scored = new ArrayList<>();
        for (StudentProfile sp : studentProfileRepository.findAll()) {
            List<Enrollment> enrollments = enrollmentRepository.findByStudentId(sp.getId());
            if (enrollments.isEmpty()) continue;
            double pct = calculateStudentOverallAttendance(sp.getId(), enrollments);
            if (pct <= 0) continue;
            scored.add(new AbstractMap.SimpleEntry<>(sp, pct));
        }
        scored.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));

        return scored.stream().limit(limit).map(entry -> {
            StudentProfile sp = entry.getKey();
            User u = sp.getUser();
            return AdminDashboardInsightsResponse.TopPerformer.builder()
                    .studentId(sp.getId())
                    .studentName(u.getFirstName() + " " + u.getLastName())
                    .enrollmentNumber(sp.getEnrollmentNumber())
                    .departmentName(sp.getDepartment() != null ? sp.getDepartment().getName() : null)
                    .semester(sp.getSemester())
                    .attendancePercentage(round(entry.getValue()))
                    .build();
        }).collect(Collectors.toList());
    }

    private List<AdminDashboardInsightsResponse.NoticeItem> buildRecentNotices(int limit, String adminEmail) {
        User sender = userRepository.findByEmailIgnoreCase(adminEmail).orElse(null);
        if (sender == null) {
            return List.of();
        }
        Set<String> seen = new HashSet<>();
        List<AdminDashboardInsightsResponse.NoticeItem> items = new ArrayList<>();
        for (Broadcast broadcast : broadcastRepository.findBySenderIdOrderByCreatedAtDesc(sender.getId())) {
            String key = broadcast.getTitle() == null ? "" : broadcast.getTitle().trim().toLowerCase();
            if (!seen.add(key)) continue;
            items.add(AdminDashboardInsightsResponse.NoticeItem.builder()
                    .id(broadcast.getId())
                    .title(broadcast.getTitle())
                    .message(broadcast.getMessage())
                    .type(broadcast.getType() != null ? broadcast.getType().name() : "GENERAL")
                    .createdAt(broadcast.getCreatedAt())
                    .build());
            if (items.size() >= limit) break;
        }
        return items;
    }

    private List<AdminDashboardInsightsResponse.EventItem> buildUpcomingEvents(int limit) {
        return placementNoticeRepository
                .findByIsActiveTrueOrderByDriveDateAsc()
                .stream()
                .filter(p -> {
                    LocalDate date = p.getDriveDate() != null ? p.getDriveDate() : p.getLastDate();
                    return date != null && !date.isBefore(LocalDate.now());
                })
                .limit(limit)
                .map(p -> AdminDashboardInsightsResponse.EventItem.builder()
                        .id(p.getId())
                        .title(p.getTitle())
                        .category("Placement")
                        .location(p.getDepartment() != null ? p.getDepartment().getName() : "Placement Cell")
                        .subtitle(p.getCompanyName())
                        .date(p.getDriveDate() != null ? p.getDriveDate() : p.getLastDate())
                        .build())
                .collect(Collectors.toList());
    }

    // ==================== Department Reports ====================

    public List<DepartmentReportResponse> getDepartmentReports() {
        List<Department> departments = departmentRepository.findAll();
        return departments.stream().map(dept -> {
            long totalStudents = studentProfileRepository.countByDepartmentId(dept.getId());
            long totalFaculty = facultyProfileRepository.countByDepartmentId(dept.getId());
            long totalCourses = courseRepository.findByDepartmentId(dept.getId()).size();

            List<Course> courses = courseRepository.findByDepartmentId(dept.getId());
            List<Long> sectionIds = new ArrayList<>();
            for (Course course : courses) {
                sectionRepository.findByCourseId(course.getId())
                        .forEach(s -> sectionIds.add(s.getId()));
            }
            long totalSections = sectionIds.size();

            double avgAttendance = calculateDepartmentAttendance(dept.getId());
            double avgPass = calculateDepartmentPassPercentage(sectionIds);

            return DepartmentReportResponse.builder()
                    .departmentId(dept.getId())
                    .departmentName(dept.getName())
                    .departmentCode(dept.getCode())
                    .totalStudents(totalStudents)
                    .totalFaculty(totalFaculty)
                    .totalCourses(totalCourses)
                    .totalSections(totalSections)
                    .averageAttendance(round(avgAttendance))
                    .averagePassPercentage(round(avgPass))
                    .averageCgpa(null) // Requires full CGPA computation; deferred
                    .build();
        }).collect(Collectors.toList());
    }

    // ==================== Subject-wise Reports ====================

    public List<SubjectReportResponse> getSubjectReports(Long departmentId) {
        List<Course> courses;
        if (departmentId != null) {
            courses = courseRepository.findByDepartmentId(departmentId);
        } else {
            courses = courseRepository.findAll();
        }

        List<SubjectReportResponse> results = new ArrayList<>();

        for (Course course : courses) {
            List<Section> sections = sectionRepository.findByCourseId(course.getId());
            for (Section section : sections) {
                List<SemesterMarks> marks = semesterMarksRepository.findBySectionId(section.getId());
                List<Enrollment> enrollments = enrollmentRepository.findBySectionId(section.getId());

                long totalEnrolled = enrollments.size();
                long totalPassed = marks.stream().filter(m -> m.getGrade() != null && !"F".equals(m.getGrade())).count();
                long totalFailed = marks.stream().filter(m -> "F".equals(m.getGrade())).count();
                double passPct = marks.isEmpty() ? 0 : (totalPassed * 100.0) / marks.size();

                Double avgMarks = marks.isEmpty() ? null :
                        marks.stream().mapToDouble(SemesterMarks::getObtainedMarks).average().orElse(0);
                Double maxMarks = marks.isEmpty() ? null : marks.get(0).getMaxMarks();

                double avgAttendance = calculateSectionAttendance(section.getId(), enrollments);

                String facultyName = null;
                if (section.getFaculty() != null) {
                    User fUser = section.getFaculty().getUser();
                    facultyName = fUser.getFirstName() + " " + fUser.getLastName();
                }

                results.add(SubjectReportResponse.builder()
                        .sectionId(section.getId())
                        .courseName(course.getName())
                        .courseCode(course.getCode())
                        .sectionName(section.getName())
                        .facultyName(facultyName)
                        .departmentName(course.getDepartment().getName())
                        .totalEnrolled(totalEnrolled)
                        .totalPassed(totalPassed)
                        .totalFailed(totalFailed)
                        .passPercentage(round(passPct))
                        .averageMarks(avgMarks != null ? round(avgMarks) : null)
                        .maxMarks(maxMarks)
                        .averageAttendance(round(avgAttendance))
                        .build());
            }
        }

        return results;
    }

    // ==================== Backlog Analysis ====================

    public BacklogReportResponse getBacklogReport(Long departmentId) {
        List<SemesterMarks> allFailures = semesterMarksRepository.findAll().stream()
                .filter(m -> "F".equals(m.getGrade()))
                .collect(Collectors.toList());

        // Group by student
        Map<Long, List<SemesterMarks>> byStudent = allFailures.stream()
                .collect(Collectors.groupingBy(m -> m.getStudent().getId()));

        List<BacklogReportResponse.StudentBacklogEntry> entries = new ArrayList<>();
        long totalBacklogs = 0;

        for (Map.Entry<Long, List<SemesterMarks>> entry : byStudent.entrySet()) {
            StudentProfile student = entry.getValue().get(0).getStudent();
            User sUser = student.getUser();

            // Filter by department if specified
            if (departmentId != null && (student.getDepartment() == null ||
                    !student.getDepartment().getId().equals(departmentId))) {
                continue;
            }

            List<BacklogReportResponse.BacklogCourse> backlogCourses = entry.getValue().stream()
                    .map(m -> BacklogReportResponse.BacklogCourse.builder()
                            .courseName(m.getSection().getCourse().getName())
                            .courseCode(m.getSection().getCourse().getCode())
                            .grade(m.getGrade())
                            .obtainedMarks(m.getObtainedMarks())
                            .maxMarks(m.getMaxMarks())
                            .build())
                    .collect(Collectors.toList());

            totalBacklogs += backlogCourses.size();

            entries.add(BacklogReportResponse.StudentBacklogEntry.builder()
                    .studentId(student.getId())
                    .enrollmentNumber(student.getEnrollmentNumber())
                    .studentName(sUser.getFirstName() + " " + sUser.getLastName())
                    .departmentName(student.getDepartment() != null ? student.getDepartment().getName() : "N/A")
                    .backlogCount(backlogCourses.size())
                    .backlogCourses(backlogCourses)
                    .build());
        }

        // Sort by backlog count descending
        entries.sort((a, b) -> Integer.compare(b.getBacklogCount(), a.getBacklogCount()));

        return BacklogReportResponse.builder()
                .totalStudentsWithBacklogs(entries.size())
                .totalBacklogInstances(totalBacklogs)
                .students(entries)
                .build();
    }

    // ==================== Attendance Summary ====================

    public List<AttendanceSummaryResponse> getAttendanceSummary() {
        List<Department> departments = departmentRepository.findAll();

        return departments.stream().map(dept -> {
            List<StudentProfile> students = studentProfileRepository.findByDepartmentId(dept.getId());
            long totalStudents = students.size();

            double totalPct = 0;
            long above75 = 0, below75 = 0, below50 = 0;

            for (StudentProfile student : students) {
                List<Enrollment> enrollments = enrollmentRepository.findByStudentId(student.getId());
                double studentPct = calculateStudentOverallAttendance(student.getId(), enrollments);

                totalPct += studentPct;
                if (studentPct >= 75) above75++;
                else if (studentPct >= 50) below75++;
                else below50++;
            }

            double avgPct = totalStudents > 0 ? totalPct / totalStudents : 0;

            return AttendanceSummaryResponse.builder()
                    .departmentId(dept.getId())
                    .departmentName(dept.getName())
                    .totalStudents(totalStudents)
                    .averageAttendancePercentage(round(avgPct))
                    .studentsAbove75(above75)
                    .studentsBelow75(below75)
                    .studentsBelow50(below50)
                    .build();
        }).collect(Collectors.toList());
    }

    // ==================== Backup Trigger ====================

    /**
     * Phase 8: Triggers a database backup.
     *  - If collego.aws.ec2-instance-id is set: issues an AWS SSM Run Command on the EC2
     *    instance to pg_dump → gzip → upload to S3.
     *  - Otherwise (local dev): returns a stub response.
     *
     * The SSM command runs asynchronously; the response returns a commandId for tracking.
     */
    public Map<String, Object> triggerBackup(String adminEmail, String ipAddress) {
        String timestamp = LocalDateTime.now().toString();
        String backupId  = "backup-" + System.currentTimeMillis();

        auditService.log(null, adminEmail, "BACKUP_TRIGGERED", null, null,
                "Database backup triggered: " + backupId, ipAddress);
        log.info("Admin {} triggered backup: {}", adminEmail, backupId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("backupId", backupId);
        result.put("timestamp", timestamp);

        // ── Cloud path: SSM Run Command on EC2 ──────────────────────────────
        if (ec2InstanceId != null && !ec2InstanceId.isBlank()
                && s3BackupBucket != null && !s3BackupBucket.isBlank()) {

            String dateStr  = LocalDateTime.now().toString().replace(":", "-").substring(0, 19);
            String s3Key    = "pg_dumps/" + dateStr + "/collego_dump.sql.gz";
            String s3Target = "s3://" + s3BackupBucket + "/" + s3Key;

            // SSM shell command — runs inside the EC2 (pg_dump in Docker container)
            String command = String.join(" && ",
                "docker exec collego-postgres pg_dump -U $DB_USERNAME $DB_NAME | gzip > /tmp/collego_dump.sql.gz",
                "aws s3 cp /tmp/collego_dump.sql.gz " + s3Target,
                "rm -f /tmp/collego_dump.sql.gz"
            );

            try {
                // Use AWS SDK v1 (already on classpath via spring-cloud-aws) or shell out to AWS CLI.
                // We shell out to `aws ssm` CLI for minimal dependency footprint.
                ProcessBuilder pb = new ProcessBuilder(
                    "aws", "ssm", "send-command",
                    "--instance-ids", ec2InstanceId,
                    "--document-name", "AWS-RunShellScript",
                    "--parameters", "commands=[\"" + command + "\"]",
                    "--comment", "Collego pg_dump " + backupId
                );
                pb.redirectErrorStream(true);
                Process proc = pb.start();
                String output;
                try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                    output = br.lines().reduce("", (a, b) -> a + b + "\n");
                }
                int exitCode = proc.waitFor();

                if (exitCode == 0) {
                    result.put("status", "INITIATED");
                    result.put("mode", "SSM_RUN_COMMAND");
                    result.put("s3Target", s3Target);
                    result.put("message", "pg_dump command dispatched via SSM. Check CloudWatch for progress.");
                    log.info("SSM backup command sent for {}: {}", backupId, s3Target);
                } else {
                    result.put("status", "SSM_DISPATCH_FAILED");
                    result.put("error", output.trim());
                    log.error("SSM send-command failed (exit {}): {}", exitCode, output);
                }

            } catch (Exception e) {
                log.error("Backup SSM dispatch error: {}", e.getMessage(), e);
                result.put("status", "ERROR");
                result.put("error", e.getMessage());
            }

        } else {
            // ── Local dev stub ───────────────────────────────────────────────
            result.put("status", "STUB");
            result.put("message", "Local dev mode: no EC2_INSTANCE_ID or S3 bucket configured. Set collego.aws.ec2-instance-id and collego.aws.s3-backup-bucket for real backup.");
            log.info("Backup stub executed (local dev) for {}", backupId);
        }

        return result;
    }

    // ==================== Helpers ====================

    private double calculateOverallAttendance() {
        List<Enrollment> allEnrollments = enrollmentRepository.findAll();
        if (allEnrollments.isEmpty()) return 0;

        double totalPct = 0;
        int count = 0;

        // Group by student to avoid double-counting
        Map<Long, List<Enrollment>> byStudent = allEnrollments.stream()
                .collect(Collectors.groupingBy(e -> e.getStudent().getId()));

        for (Map.Entry<Long, List<Enrollment>> entry : byStudent.entrySet()) {
            double pct = calculateStudentOverallAttendance(entry.getKey(), entry.getValue());
            totalPct += pct;
            count++;
        }

        return count > 0 ? totalPct / count : 0;
    }

    private double calculateStudentOverallAttendance(Long studentId, List<Enrollment> enrollments) {
        long totalClasses = 0, totalPresent = 0;
        for (Enrollment enrollment : enrollments) {
            long classes = attendanceRepository.countByStudentIdAndSectionId(studentId, enrollment.getSection().getId());
            long present = attendanceRepository.countByStudentIdAndSectionIdAndStatus(
                    studentId, enrollment.getSection().getId(), AttendanceStatus.PRESENT);
            totalClasses += classes;
            totalPresent += present;
        }
        return totalClasses > 0 ? (totalPresent * 100.0) / totalClasses : 0;
    }

    private double calculateOverallPassPercentage() {
        List<SemesterMarks> allMarks = semesterMarksRepository.findAll();
        if (allMarks.isEmpty()) return 0;
        long passed = allMarks.stream().filter(m -> m.getGrade() != null && !"F".equals(m.getGrade())).count();
        return (passed * 100.0) / allMarks.size();
    }

    private double calculateDepartmentAttendance(Long departmentId) {
        List<StudentProfile> students = studentProfileRepository.findByDepartmentId(departmentId);
        if (students.isEmpty()) return 0;

        double totalPct = 0;
        for (StudentProfile student : students) {
            List<Enrollment> enrollments = enrollmentRepository.findByStudentId(student.getId());
            totalPct += calculateStudentOverallAttendance(student.getId(), enrollments);
        }
        return totalPct / students.size();
    }

    private double calculateDepartmentPassPercentage(List<Long> sectionIds) {
        if (sectionIds.isEmpty()) return 0;

        long total = 0, passed = 0;
        for (Long sectionId : sectionIds) {
            List<SemesterMarks> marks = semesterMarksRepository.findBySectionId(sectionId);
            total += marks.size();
            passed += marks.stream().filter(m -> m.getGrade() != null && !"F".equals(m.getGrade())).count();
        }
        return total > 0 ? (passed * 100.0) / total : 0;
    }

    private double calculateSectionAttendance(Long sectionId, List<Enrollment> enrollments) {
        if (enrollments.isEmpty()) return 0;

        double totalPct = 0;
        for (Enrollment enrollment : enrollments) {
            long total = attendanceRepository.countByStudentIdAndSectionId(enrollment.getStudent().getId(), sectionId);
            long present = attendanceRepository.countByStudentIdAndSectionIdAndStatus(
                    enrollment.getStudent().getId(), sectionId, AttendanceStatus.PRESENT);
            double pct = total > 0 ? (present * 100.0) / total : 0;
            totalPct += pct;
        }
        return totalPct / enrollments.size();
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private UserResponse buildUserResponse(User user) {
        return userService.getUserById(user.getId());
    }

    // ==================== Broadcast Center ====================

    @Transactional
    public BroadcastResponse createBroadcast(String adminEmail, CreateBroadcastRequest request) {
        return createBroadcast(adminEmail, request, null);
    }

    @Transactional
    public BroadcastResponse createBroadcast(String adminEmail, CreateBroadcastRequest request, MultipartFile file) {
        User sender = userRepository.findByEmailIgnoreCase(adminEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Admin account not found"));

        BroadcastAudience audience;
        try {
            audience = BroadcastAudience.valueOf(request.getAudience().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Unsupported audience: " + request.getAudience());
        }

        NotificationType type;
        try {
            type = request.getType() != null && !request.getType().isBlank()
                    ? NotificationType.valueOf(request.getType().trim().toUpperCase(Locale.ROOT))
                    : NotificationType.GENERAL;
        } catch (IllegalArgumentException ex) {
            type = NotificationType.GENERAL;
        }

        Department department = null;
        Integer targetYear = null;
        User singleRecipient = null;
        List<User> recipients;

        switch (audience) {
            case ALL_STUDENTS -> recipients = studentProfiles().stream()
                    .map(StudentProfile::getUser).filter(Objects::nonNull).collect(Collectors.toList());
            case YEAR_STUDENTS -> {
                targetYear = request.getTargetYear();
                if (targetYear == null || targetYear < 1 || targetYear > 4) {
                    throw new BadRequestException("Select a year between I Year and Final Year.");
                }
                final Integer year = targetYear;
                recipients = studentProfiles().stream()
                        .filter(s -> Objects.equals(
                                com.collego.util.AcademicYearUtils.fromSemester(s.getSemester()), year))
                        .map(StudentProfile::getUser).filter(Objects::nonNull).collect(Collectors.toList());
            }
            case DEPARTMENT_STUDENTS -> {
                department = requireDepartment(request.getDepartmentId());
                recipients = studentProfileRepository.findByDepartmentId(department.getId()).stream()
                        .map(StudentProfile::getUser).filter(Objects::nonNull).collect(Collectors.toList());
            }
            case ALL_FACULTY -> recipients = facultyProfiles().stream()
                    .map(FacultyProfile::getUser).filter(Objects::nonNull).collect(Collectors.toList());
            case DEPARTMENT_FACULTY -> {
                department = requireDepartment(request.getDepartmentId());
                recipients = facultyProfileRepository.findByDepartmentId(department.getId()).stream()
                        .map(FacultyProfile::getUser).filter(Objects::nonNull).collect(Collectors.toList());
            }
            case STUDENT, FACULTY -> {
                if (request.getUserId() == null) {
                    throw new BadRequestException("Select the person who should receive this message.");
                }
                singleRecipient = userRepository.findById(request.getUserId())
                        .orElseThrow(() -> new ResourceNotFoundException("Recipient not found"));
                Role requiredRole = audience == BroadcastAudience.STUDENT ? Role.STUDENT : Role.FACULTY;
                if (singleRecipient.getRole() != requiredRole) {
                    throw new BadRequestException("The selected user is not a " + requiredRole.name().toLowerCase(Locale.ROOT) + ".");
                }
                recipients = List.of(singleRecipient);
            }
            default -> throw new BadRequestException("Unsupported audience: " + audience);
        }

        List<User> distinctRecipients = recipients.stream()
                .filter(User::isActive)
                .collect(Collectors.toMap(User::getId, u -> u, (a, b) -> a, LinkedHashMap::new))
                .values().stream().collect(Collectors.toList());

        if (distinctRecipients.isEmpty()) {
            throw new BadRequestException("No active recipients match the selected audience.");
        }

        BroadcastAttachmentService.StoredAttachment attachment =
                file != null && !file.isEmpty() ? broadcastAttachmentService.store(file) : null;

        Broadcast broadcast = Broadcast.builder()
                .sender(sender)
                .title(request.getTitle().trim())
                .message(request.getMessage().trim())
                .type(type)
                .audience(audience)
                .targetYear(targetYear)
                .department(department)
                .recipient(singleRecipient)
                .recipientCount(distinctRecipients.size())
                .attachmentFileName(attachment != null ? attachment.fileName() : null)
                .attachmentPath(attachment != null ? attachment.path() : null)
                .attachmentContentType(attachment != null ? attachment.contentType() : null)
                .build();
        broadcast = broadcastRepository.save(broadcast);

        for (User user : distinctRecipients) {
            notificationRepository.save(Notification.builder()
                    .user(user)
                    .title(broadcast.getTitle())
                    .message(broadcast.getMessage())
                    .type(type)
                    .category(NotificationCategory.NOTICE)
                    .attachmentFileName(broadcast.getAttachmentFileName())
                    .attachmentPath(broadcast.getAttachmentPath())
                    .attachmentContentType(broadcast.getAttachmentContentType())
                    .build());
        }

        log.info("Admin {} broadcast '{}' ({}) to {} recipient(s)", adminEmail,
                broadcast.getTitle(), audience, distinctRecipients.size());
        return mapBroadcast(broadcast);
    }

    public List<BroadcastResponse> listBroadcasts() {
        return broadcastRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(this::mapBroadcast)
                .collect(Collectors.toList());
    }

    public List<BroadcastResponse> listBroadcastsBy(String adminEmail) {
        User sender = userRepository.findByEmailIgnoreCase(adminEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Admin account not found"));
        return broadcastRepository.findBySenderIdOrderByCreatedAtDesc(sender.getId()).stream()
                .map(this::mapBroadcast)
                .collect(Collectors.toList());
    }

    private List<StudentProfile> studentProfiles() {
        return studentProfileRepository.findAll();
    }

    private List<FacultyProfile> facultyProfiles() {
        return facultyProfileRepository.findAll();
    }

    private Department requireDepartment(Long departmentId) {
        if (departmentId == null) {
            throw new BadRequestException("Select a department.");
        }
        return departmentRepository.findById(departmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Department not found"));
    }

    private BroadcastResponse mapBroadcast(Broadcast broadcast) {
        String deptName = broadcast.getDepartment() != null ? broadcast.getDepartment().getName() : null;
        String audienceLabel = switch (broadcast.getAudience()) {
            case ALL_STUDENTS -> "All students";
            case YEAR_STUDENTS -> com.collego.util.AcademicYearUtils.label(broadcast.getTargetYear()) + " students";
            case DEPARTMENT_STUDENTS -> deptName != null ? deptName + " students" : "Department students";
            case ALL_FACULTY -> "All faculty";
            case DEPARTMENT_FACULTY -> deptName != null ? deptName + " faculty" : "Department faculty";
            case STUDENT -> "Student · " + recipientName(broadcast.getRecipient());
            case FACULTY -> "Faculty · " + recipientName(broadcast.getRecipient());
        };
        return BroadcastResponse.builder()
                .id(broadcast.getId())
                .title(broadcast.getTitle())
                .message(broadcast.getMessage())
                .type(broadcast.getType().name())
                .audience(broadcast.getAudience().name())
                .audienceLabel(audienceLabel)
                .targetYear(broadcast.getTargetYear())
                .departmentId(broadcast.getDepartment() != null ? broadcast.getDepartment().getId() : null)
                .departmentName(deptName)
                .recipientName(broadcast.getRecipient() != null ? recipientName(broadcast.getRecipient()) : null)
                .recipientCount(broadcast.getRecipientCount())
                .createdAt(broadcast.getCreatedAt())
                .attachmentFileName(broadcast.getAttachmentFileName())
                .hasAttachment(broadcast.getAttachmentPath() != null && !broadcast.getAttachmentPath().isBlank())
                .build();
    }

    /** Admin-side download of the file attached to a broadcast they sent. */
    @Transactional(readOnly = true)
    public BroadcastAttachmentService.DownloadedAttachment downloadBroadcastAttachment(
            String adminEmail, Long broadcastId) {
        Broadcast broadcast = broadcastRepository.findById(broadcastId)
                .orElseThrow(() -> new ResourceNotFoundException("Broadcast not found: " + broadcastId));
        String senderEmail = broadcast.getSender() != null ? broadcast.getSender().getEmail() : null;
        if (senderEmail == null || !senderEmail.equalsIgnoreCase(adminEmail)) {
            throw new AccessDeniedException("You can only open attachments from broadcasts you sent.");
        }
        return broadcastAttachmentService.download(
                broadcast.getAttachmentPath(),
                broadcast.getAttachmentFileName(),
                broadcast.getAttachmentContentType());
    }

    private String recipientName(User user) {
        return user != null ? (user.getFirstName() + " " + user.getLastName()).trim() : "—";
    }

}
