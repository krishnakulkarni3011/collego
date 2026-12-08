package com.collego.controller;

import com.collego.dto.*;
import com.collego.repository.AuditLogRepository;
import com.collego.service.AdminPortalService;
import com.collego.service.DepartmentService;
import com.collego.service.FacultyDirectoryService;
import com.collego.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminController {

    private final UserService userService;
    private final DepartmentService departmentService;
    private final AuditLogRepository auditLogRepository;
    private final AdminPortalService adminPortalService;
    private final FacultyDirectoryService facultyDirectoryService;

    // ==================== User Management (Phase 1) ====================

    @PostMapping("/users")
    public ResponseEntity<UserResponse> createUser(@Valid @RequestBody CreateUserRequest request,
                                                    Authentication auth,
                                                    HttpServletRequest httpRequest) {
        String adminEmail = auth.getName();
        String ipAddress = httpRequest.getRemoteAddr();
        UserResponse response = userService.createUser(request, adminEmail, ipAddress);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/users")
    public ResponseEntity<List<UserResponse>> listUsers(
            @RequestParam(required = false) String role,
            @RequestParam(required = false) Boolean active) {
        List<UserResponse> users = userService.getAllUsers();

        // Filter by role if specified
        if (role != null && !role.isEmpty()) {
            users = users.stream()
                    .filter(u -> u.getRole().equalsIgnoreCase(role))
                    .collect(Collectors.toList());
        }

        // Filter by active status if specified
        if (active != null) {
            users = users.stream()
                    .filter(u -> u.isActive() == active)
                    .collect(Collectors.toList());
        }

        return ResponseEntity.ok(users);
    }

    /**
     * Paginated + searchable directory. Kept separate from /users so existing
     * clients keep receiving the full list.
     */
    @GetMapping("/users/page")
    public ResponseEntity<Map<String, Object>> listUsersPage(
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        List<UserResponse> users = userService.getAllUsers();
        if (role != null && !role.isEmpty()) {
            users = users.stream()
                    .filter(u -> u.getRole().equalsIgnoreCase(role))
                    .collect(Collectors.toList());
        }
        if (q != null && !q.isBlank()) {
            String needle = q.trim().toLowerCase();
            users = users.stream()
                    .filter(u -> (u.getFirstName() + " " + u.getLastName() + " " + u.getEmail())
                            .toLowerCase().contains(needle))
                    .collect(Collectors.toList());
        }

        int safeSize = Math.max(1, Math.min(size, 100));
        int total = users.size();
        int totalPages = (int) Math.ceil(total / (double) safeSize);
        int from = Math.min(page * safeSize, total);
        int to = Math.min(from + safeSize, total);

        return ResponseEntity.ok(Map.of(
                "content", users.subList(from, to),
                "page", page,
                "size", safeSize,
                "totalElements", total,
                "totalPages", totalPages));
    }

    @GetMapping("/users/{id}")
    public ResponseEntity<UserResponse> getUserById(@PathVariable Long id) {
        UserResponse response = userService.getUserById(id);
        return ResponseEntity.ok(response);
    }

    @PutMapping("/users/{id}")
    public ResponseEntity<UserResponse> updateUser(@PathVariable Long id,
                                                    @RequestBody UpdateUserRequest request,
                                                    Authentication auth,
                                                    HttpServletRequest httpRequest) {
        UserResponse response = adminPortalService.updateUser(id, request, auth.getName(), httpRequest.getRemoteAddr());
        return ResponseEntity.ok(response);
    }

    @PutMapping("/users/{id}/password")
    public ResponseEntity<Void> setUserPassword(@PathVariable Long id,
                                                 @Valid @RequestBody SetPasswordRequest request) {
        userService.setPassword(id, request.getPassword());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{id}/deactivate")
    public ResponseEntity<UserResponse> deactivateUser(@PathVariable Long id,
                                                        Authentication auth,
                                                        HttpServletRequest httpRequest) {
        String adminEmail = auth.getName();
        String ipAddress = httpRequest.getRemoteAddr();
        UserResponse response = userService.deactivateUser(id, adminEmail, ipAddress);
        return ResponseEntity.ok(response);
    }

    @PutMapping("/users/{id}/activate")
    public ResponseEntity<UserResponse> activateUser(@PathVariable Long id,
                                                      Authentication auth,
                                                      HttpServletRequest httpRequest) {
        String adminEmail = auth.getName();
        String ipAddress = httpRequest.getRemoteAddr();
        UserResponse response = userService.activateUser(id, adminEmail, ipAddress);
        return ResponseEntity.ok(response);
    }

    // ==================== Faculty Resumes ====================

    /** Faculty-uploaded resumes awaiting review (status optional: PENDING/APPROVED/REJECTED). */
    @GetMapping("/faculty-resumes")
    public ResponseEntity<List<FacultyDirectoryResponse>> listFacultyResumes(
            @RequestParam(required = false) String status) {
        return ResponseEntity.ok(facultyDirectoryService.listForAdmin(status));
    }

    @PutMapping("/faculty/{facultyId}/resume/approve")
    public ResponseEntity<FacultyDirectoryResponse> approveFacultyResume(@PathVariable Long facultyId) {
        return ResponseEntity.ok(facultyDirectoryService.reviewResume(facultyId, true, null));
    }

    @PutMapping("/faculty/{facultyId}/resume/reject")
    public ResponseEntity<FacultyDirectoryResponse> rejectFacultyResume(
            @PathVariable Long facultyId,
            @RequestBody(required = false) Map<String, String> body) {
        String note = body != null ? body.get("note") : null;
        return ResponseEntity.ok(facultyDirectoryService.reviewResume(facultyId, false, note));
    }

    // ==================== Broadcast Center ====================

    @PostMapping("/broadcasts")
    public ResponseEntity<BroadcastResponse> createBroadcast(
            Authentication auth,
            @Valid @RequestBody CreateBroadcastRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminPortalService.createBroadcast(auth.getName(), request));
    }

    /** Broadcast with an optional attachment (multipart/form-data). */
    @PostMapping(value = "/broadcasts/with-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<BroadcastResponse> createBroadcastWithFile(
            Authentication auth,
            @RequestPart("data") @Valid CreateBroadcastRequest request,
            @RequestPart(value = "file", required = false) MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminPortalService.createBroadcast(auth.getName(), request, file));
    }

    /** Messages sent by the signed-in admin, newest first. */
    @GetMapping("/broadcasts")
    public ResponseEntity<List<BroadcastResponse>> listBroadcasts(Authentication auth) {
        return ResponseEntity.ok(adminPortalService.listBroadcastsBy(auth.getName()));
    }

    /** View/download the attachment of a broadcast sent by the signed-in admin. */
    @GetMapping("/broadcasts/{id}/attachment")
    public ResponseEntity<byte[]> viewBroadcastAttachment(
            Authentication auth,
            @PathVariable Long id,
            @RequestParam(value = "download", defaultValue = "false") boolean download) {
        return NotificationAttachmentController.fileResponse(
                adminPortalService.downloadBroadcastAttachment(auth.getName(), id), download);
    }

    // ==================== Bulk Import (Phase 5) ====================

    @PostMapping("/users/import")
    public ResponseEntity<BulkImportResponse> bulkImportUsers(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "role", required = false) String role,
            @RequestParam(value = "departmentId", required = false) Long departmentId,
            @RequestParam(value = "year", required = false) Integer year,
            Authentication auth,
            HttpServletRequest httpRequest) {
        BulkImportResponse response = adminPortalService.bulkImportUsers(
                file, role, departmentId, year, auth.getName(), httpRequest.getRemoteAddr());
        return ResponseEntity.ok(response);
    }

    // ==================== Audit Logs ====================

    @GetMapping("/audit-logs")
    public ResponseEntity<List<AuditLogResponse>> getAuditLogs() {
        List<AuditLogResponse> logs = auditLogRepository.findAllByOrderByTimestampDesc()
                .stream()
                .map(log -> AuditLogResponse.builder()
                        .id(log.getId())
                        .userId(log.getUserId())
                        .userEmail(log.getUserEmail())
                        .action(log.getAction())
                        .entityType(log.getEntityType())
                        .entityId(log.getEntityId())
                        .details(log.getDetails())
                        .ipAddress(log.getIpAddress())
                        .timestamp(log.getTimestamp() != null ? log.getTimestamp() : java.time.LocalDateTime.now())
                        .build())
                .collect(Collectors.toList());
        return ResponseEntity.ok(logs);
    }

    @GetMapping("/audit-logs/page")
    public ResponseEntity<Map<String, Object>> getAuditLogsPage(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        Page<com.collego.entity.AuditLog> result = auditLogRepository
                .findAllByOrderByTimestampDesc(
                        PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 100))));

        List<AuditLogResponse> content = result.getContent().stream()
                .map(log -> AuditLogResponse.builder()
                        .id(log.getId())
                        .userId(log.getUserId())
                        .userEmail(log.getUserEmail())
                        .action(log.getAction())
                        .entityType(log.getEntityType())
                        .entityId(log.getEntityId())
                        .details(log.getDetails())
                        .ipAddress(log.getIpAddress())
                        .timestamp(log.getTimestamp() != null ? log.getTimestamp() : java.time.LocalDateTime.now())
                        .build())
                .collect(Collectors.toList());

        return ResponseEntity.ok(Map.of(
                "content", content,
                "page", result.getNumber(),
                "size", result.getSize(),
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages()));
    }

    // ==================== Departments ====================

    @PostMapping("/departments")
    public ResponseEntity<DepartmentResponse> createDepartment(@Valid @RequestBody CreateDepartmentRequest request) {
        DepartmentResponse response = departmentService.createDepartment(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    // ==================== System Overview (Phase 5) ====================

    @GetMapping("/overview")
    public ResponseEntity<SystemOverviewResponse> getSystemOverview() {
        return ResponseEntity.ok(adminPortalService.getSystemOverview());
    }

    @GetMapping("/dashboard/insights")
    public ResponseEntity<AdminDashboardInsightsResponse> getDashboardInsights(Authentication auth) {
        return ResponseEntity.ok(adminPortalService.getDashboardInsights(auth.getName()));
    }

    // ==================== Reports (Phase 5) ====================

    @GetMapping("/reports/departments")
    public ResponseEntity<List<DepartmentReportResponse>> getDepartmentReports() {
        return ResponseEntity.ok(adminPortalService.getDepartmentReports());
    }

    @GetMapping("/reports/subjects")
    public ResponseEntity<List<SubjectReportResponse>> getSubjectReports(
            @RequestParam(required = false) Long departmentId) {
        return ResponseEntity.ok(adminPortalService.getSubjectReports(departmentId));
    }

    @GetMapping("/reports/backlogs")
    public ResponseEntity<BacklogReportResponse> getBacklogReport(
            @RequestParam(required = false) Long departmentId) {
        return ResponseEntity.ok(adminPortalService.getBacklogReport(departmentId));
    }

    @GetMapping("/reports/attendance")
    public ResponseEntity<List<AttendanceSummaryResponse>> getAttendanceSummary() {
        return ResponseEntity.ok(adminPortalService.getAttendanceSummary());
    }

    // ==================== Backup (Phase 5 - Stub) ====================

    @PostMapping("/backup")
    public ResponseEntity<Map<String, Object>> triggerBackup(
            Authentication auth,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(adminPortalService.triggerBackup(
                auth.getName(), httpRequest.getRemoteAddr()));
    }
}
