package com.collego.service;

import com.collego.entity.*;
import com.collego.exception.ResourceNotFoundException;
import com.collego.exception.BadRequestException;
import com.collego.repository.AssignmentSubmissionRepository;
import com.collego.repository.AttendanceRepository;
import com.collego.repository.EnrollmentRepository;
import com.collego.repository.FacultyProfileRepository;
import com.collego.repository.InternalMarksRepository;
import com.collego.repository.SectionRepository;
import com.lowagie.text.*;
import com.lowagie.text.Font;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Generates the downloadable performance sheet for one teaching section.
 * Access is restricted to the faculty member who owns the section.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@SuppressWarnings("null")
public class FacultySectionPdfService {

    private static final double IA_MAX = 50;
    private static final double IA_SCALED_MAX = 20;
    private static final double ASSIGNMENT_SCALED_MAX = 10;
    private static final double TOTAL_MAX = 50;

    private static final Font TITLE_FONT = new Font(Font.HELVETICA, 14, Font.BOLD, new Color(0, 51, 102));
    private static final Font HEADER_FONT = new Font(Font.HELVETICA, 7.5f, Font.BOLD, Color.WHITE);
    private static final Font BODY_FONT = new Font(Font.HELVETICA, 7.5f, Font.NORMAL, Color.BLACK);
    private static final Font BODY_BOLD_FONT = new Font(Font.HELVETICA, 7.5f, Font.BOLD, Color.BLACK);

    private final FacultyProfileRepository facultyProfileRepository;
    private final SectionRepository sectionRepository;
    private final EnrollmentRepository enrollmentRepository;
    private final InternalMarksRepository internalMarksRepository;
    private final AttendanceRepository attendanceRepository;
    private final AssignmentSubmissionRepository assignmentSubmissionRepository;

    @Transactional(readOnly = true)
    public byte[] generateSectionStudentsPdf(String facultyEmail, Long sectionId) {
        FacultyProfile faculty = facultyProfileRepository.findByUserEmailIgnoreCase(facultyEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Faculty profile not found for " + facultyEmail));

        com.collego.entity.Section section = sectionRepository.findById(sectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Section not found: " + sectionId));

        if (section.getFaculty() == null || !section.getFaculty().getId().equals(faculty.getId())) {
            throw new BadRequestException("You are not assigned to section: " + section.getName());
        }

        List<Enrollment> enrollments = enrollmentRepository.findBySectionId(sectionId).stream()
                .sorted(Comparator.comparing(e -> e.getStudent().getEnrollmentNumber() == null
                        ? "" : e.getStudent().getEnrollmentNumber()))
                .toList();

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 20, 20, 20, 20);
            PdfWriter.getInstance(document, baos);
            document.open();

            Paragraph title = new Paragraph("STUDENT PERFORMANCE", TITLE_FONT);
            title.setAlignment(Element.ALIGN_CENTER);
            document.add(title);
            document.add(new Paragraph(" "));

            addStudentTable(document, section, enrollments);
            document.close();
            return baos.toByteArray();
        } catch (Exception e) {
            log.error("Failed to generate student performance PDF for section {}", sectionId, e);
            throw new RuntimeException("Failed to generate student performance PDF", e);
        }
    }

    private void addStudentTable(Document document, com.collego.entity.Section section,
                                 List<Enrollment> enrollments) throws DocumentException {
        PdfPTable table = new PdfPTable(10);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{0.4f, 1.25f, 1.8f, 0.85f, 0.85f, 0.85f, 0.85f, 1.05f, 0.95f, 1.15f});
        table.setHeaderRows(1);

        Color headerBg = new Color(0, 51, 102);
        addHeaderCell(table, "Sl.", headerBg);
        addHeaderCell(table, "USN", headerBg);
        addHeaderCell(table, "Student Name", headerBg);
        addHeaderCell(table, "IA-1 / 50", headerBg);
        addHeaderCell(table, "IA-2 / 50", headerBg);
        addHeaderCell(table, "IA-1 / 20", headerBg);
        addHeaderCell(table, "IA-2 / 20", headerBg);
        addHeaderCell(table, "Assignment / 10", headerBg);
        addHeaderCell(table, "Total / 50", headerBg);
        addHeaderCell(table, "Attendance", headerBg);

        if (enrollments.isEmpty()) {
            PdfPCell empty = new PdfPCell(new Phrase("No students are enrolled in this section.", BODY_FONT));
            empty.setColspan(10);
            empty.setHorizontalAlignment(Element.ALIGN_CENTER);
            empty.setPadding(10);
            table.addCell(empty);
            document.add(table);
            return;
        }

        int index = 1;
        for (Enrollment enrollment : enrollments) {
            StudentProfile student = enrollment.getStudent();
            User user = student.getUser();
            Color rowBg = index % 2 == 0 ? new Color(240, 245, 250) : Color.WHITE;

            Double ia1 = null;
            Double ia2 = null;
            for (InternalMarks mark : internalMarksRepository.findByStudentIdAndSectionId(student.getId(), section.getId())) {
                if ("IA-1".equals(mark.getExamName())) ia1 = mark.getObtainedMarks();
                if ("IA-2".equals(mark.getExamName())) ia2 = mark.getObtainedMarks();
            }

            double ia1Scaled = ia1 == null ? 0 : scale(ia1, IA_MAX, IA_SCALED_MAX);
            double ia2Scaled = ia2 == null ? 0 : scale(ia2, IA_MAX, IA_SCALED_MAX);

            BigDecimal assignmentObtained = BigDecimal.ZERO;
            double assignmentMax = 0;
            for (AssignmentSubmission submission : assignmentSubmissionRepository.findByStudentId(student.getId())) {
                if (submission.getAssignment() == null || submission.getAssignment().getSection() == null) continue;
                if (!submission.getAssignment().getSection().getId().equals(section.getId())) continue;
                if (submission.getMarks() == null) continue;
                assignmentObtained = assignmentObtained.add(submission.getMarks());
                assignmentMax += submission.getAssignment().getMaxMarks() == null ? 10 : submission.getAssignment().getMaxMarks();
            }
            double assignmentScaled = scale(assignmentObtained.doubleValue(), assignmentMax, ASSIGNMENT_SCALED_MAX);

            double total = round1(ia1Scaled + ia2Scaled + assignmentScaled);

            long totalClasses = attendanceRepository.countByStudentIdAndSectionId(student.getId(), section.getId());
            long present = attendanceRepository.countByStudentIdAndSectionIdAndStatus(
                    student.getId(), section.getId(), AttendanceStatus.PRESENT);
            String attendance = totalClasses == 0 ? "-"
                    : present + " / " + totalClasses + " (" + Math.round((present * 100.0) / totalClasses) + "% )";

            addDataCell(table, String.valueOf(index++), rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, value(student.getEnrollmentNumber()), rowBg, Element.ALIGN_LEFT, false);
            addDataCell(table, value(user.getFirstName() + " " + user.getLastName()), rowBg, Element.ALIGN_LEFT, true);
            addDataCell(table, ia1 == null ? "-" : value(ia1) + " / 50", rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, ia2 == null ? "-" : value(ia2) + " / 50", rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, ia1 == null ? "-" : fmt(ia1Scaled) + " / 20", rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, ia2 == null ? "-" : fmt(ia2Scaled) + " / 20", rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, assignmentMax == 0 ? "-" : fmt(assignmentScaled) + " / 10", rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, fmt(total) + " / 50", rowBg, Element.ALIGN_CENTER, true);
            addDataCell(table, attendance, rowBg, Element.ALIGN_CENTER, false);
        }

        document.add(table);
    }

    private double scale(double obtained, double max, double target) {
        if (max <= 0) return 0;
        return round1((obtained / max) * target);
    }

    private double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private String fmt(double value) {
        return String.format(Locale.US, "%.1f", value);
    }

    private void addHeaderCell(PdfPTable table, String text, Color background) {
        PdfPCell cell = new PdfPCell(new Phrase(text, HEADER_FONT));
        cell.setBackgroundColor(background);
        cell.setHorizontalAlignment(Element.ALIGN_CENTER);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(4);
        table.addCell(cell);
    }

    private void addDataCell(PdfPTable table, String text, Color background, int alignment, boolean bold) {
        PdfPCell cell = new PdfPCell(new Phrase(text, bold ? BODY_BOLD_FONT : BODY_FONT));
        cell.setBackgroundColor(background);
        cell.setHorizontalAlignment(alignment);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(3.2f);
        table.addCell(cell);
    }

    private String value(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private String value(Number value) {
        return value == null ? "-" : value.toString();
    }
}
