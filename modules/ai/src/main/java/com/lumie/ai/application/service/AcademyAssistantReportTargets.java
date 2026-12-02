package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.response.SemanticExecution.ReportGenerationPreviewEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportPreviewOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportTarget;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import com.lumie.exam.api.ExamReportRequestService;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.StudentAccountLink;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AcademyAssistantReportTargets {
    private static final int MAX_REPORTS = 1000;
    private final ExamAssistantService exams;
    private final ExamReportRequestService requests;
    private final StudentService students;

    public record Preview(ReportGenerationPreviewEvidence evidence, List<Long> studentIds) {
        public Preview { studentIds = List.copyOf(studentIds); }
    }

    public Preview resolve(String examName) {
        var matches = exams.findPurposeExams(examName, ExamPurpose.EXAM_MANAGEMENT);
        if (matches.isEmpty()) return unavailable(ReportPreviewOutcome.NOT_FOUND, examName);
        if (matches.size() != 1) return unavailable(ReportPreviewOutcome.AMBIGUOUS, examName);
        var exam = matches.getFirst();
        var candidates = requests.reportStudentIds(exam.id(), MAX_REPORTS + 1);
        if (candidates.size() > MAX_REPORTS) return unavailable(ReportPreviewOutcome.LIMIT_EXCEEDED, exam.name());
        var registered = students.findAccountLinksByStudentIds(candidates).stream()
                .map(StudentAccountLink::studentId).collect(Collectors.toSet());
        var ids = candidates.stream().filter(registered::contains).toList();
        if (ids.isEmpty()) return unavailable(ReportPreviewOutcome.NO_STUDENTS, exam.name());
        var target = new ReportTarget(exam.id(), AcademyAssistantTurnService.fingerprint(ids.toString()));
        return new Preview(new ReportGenerationPreviewEvidence(ReportPreviewOutcome.READY, exam.name(), ids.size(), target), ids);
    }

    private Preview unavailable(ReportPreviewOutcome outcome, String examName) {
        return new Preview(new ReportGenerationPreviewEvidence(outcome, examName, 0, null), List.of());
    }
}
