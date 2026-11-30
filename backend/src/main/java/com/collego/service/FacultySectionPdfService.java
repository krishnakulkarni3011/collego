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

/**
 * Generates the downloadable performance sheet for one teaching section.
 * Access is restricted to the faculty member who owns the section.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@SuppressWarnings("null")
public class FacultySectionPdfService {

    private static final Font TITLE_FONT = new Font(Font.HELVETICA, 14, Font.BOLD, new Color(0, 51, 102));
    private static final Font HEADER_FONT = new Font(Font.HELVETICA, 8, Font.BOLD, Color.WHITE);
    private static final Font BODY_FONT = new Font(Font.HELVETICA, 8, Font.NORMAL, Color.BLACK);
    private static final Font BODY_BOLD_FONT = new Font(Font.HELVETICA, 8, Font.BOLD, Color.BLACK);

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
            Document document = new Document(PageSize.A4.rotate(), 24, 24, 24, 24);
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
        PdfPTable table = new PdfPTable(7);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{0.5f, 1.4f, 2.1f, 0.9f, 0.9f, 1.3f, 1.3f});
        table.setHeaderRows(1);

        Color headerBg = new Color(0, 51, 102);
        addHeaderCell(table, "Sl.", headerBg);
        addHeaderCell(table, "USN", headerBg);
        addHeaderCell(table, "Student Name", headerBg);
        addHeaderCell(table, "IA-1", headerBg);
        addHeaderCell(table, "IA-2", headerBg);
        addHeaderCell(table, "Assignment Marks", headerBg);
        addHeaderCell(table, "Attendance", headerBg);

        if (enrollments.isEmpty()) {
            PdfPCell empty = new PdfPCell(new Phrase("No students are enrolled in this section.", BODY_FONT));
            empty.setColspan(7);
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

            String ia1 = "-";
            String ia2 = "-";
            for (InternalMarks mark : internalMarksRepository.findByStudentIdAndSectionId(student.getId(), section.getId())) {
                String display = value(mark.getObtainedMarks()) + " / " + value(mark.getMaxMarks());
                if ("IA-1".equals(mark.getExamName())) ia1 = display;
                if ("IA-2".equals(mark.getExamName())) ia2 = display;
            }

            BigDecimal obtained = BigDecimal.ZERO;
            int maxMarks = 0;
            for (AssignmentSubmission submission : assignmentSubmissionRepository.findByStudentId(student.getId())) {
                if (submission.getAssignment() == null || submission.getAssignment().getSection() == null) continue;
                if (!submission.getAssignment().getSection().getId().equals(section.getId())) continue;
                if (submission.getMarks() == null) continue;
                obtained = obtained.add(submission.getMarks());
                maxMarks += submission.getAssignment().getMaxMarks() == null ? 10 : submission.getAssignment().getMaxMarks();
            }
            String assignmentMarks = maxMarks == 0 ? "-" : obtained.stripTrailingZeros().toPlainString() + " / " + maxMarks;

            long totalClasses = attendanceRepository.countByStudentIdAndSectionId(student.getId(), section.getId());
            long present = attendanceRepository.countByStudentIdAndSectionIdAndStatus(
                    student.getId(), section.getId(), AttendanceStatus.PRESENT);
            String attendance = totalClasses == 0 ? "-"
                    : present + " / " + totalClasses + " (" + Math.round((present * 100.0) / totalClasses) + "%)";

            addDataCell(table, String.valueOf(index++), rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, value(student.getEnrollmentNumber()), rowBg, Element.ALIGN_LEFT, false);
            addDataCell(table, value(user.getFirstName() + " " + user.getLastName()), rowBg, Element.ALIGN_LEFT, true);
            addDataCell(table, ia1, rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, ia2, rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, assignmentMarks, rowBg, Element.ALIGN_CENTER, false);
            addDataCell(table, attendance, rowBg, Element.ALIGN_CENTER, false);
        }

        document.add(table);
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
        cell.setPadding(3.5f);
        table.addCell(cell);
    }

    private String value(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private String value(Number value) {
        return value == null ? "-" : value.toString();
    }
}
