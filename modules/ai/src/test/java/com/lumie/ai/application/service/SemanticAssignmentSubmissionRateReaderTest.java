package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticAssignmentSubmissionRateReader;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentSubmissionRate;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.api.AssignmentService.SubmissionCounts;
import com.lumie.auth.api.AuthService;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import com.lumie.exam.api.ExamAssistantService.ExamReference;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SemanticAssignmentSubmissionRateReaderTest {
    private final ExamAssistantService exams = mock(ExamAssistantService.class);
    private final AssignmentService assignments = mock(AssignmentService.class);
    private final SemanticAssignmentSubmissionRateReader reader =
            new SemanticAssignmentSubmissionRateReader(exams, assignments, mock(AuthService.class),
                    mock(com.lumie.student.api.StudentService.class));

    @Test
    void rechecksAssignmentVisibilityUsingCurrentInstructorScope() {
        var scope = new AccessScope(7L, 40L, "INSTRUCTOR", List.of(30L), List.of(21L), true);
        var query = new AssignmentSubmissionRate("A1");
        when(exams.findPurposeExams("A1", ExamPurpose.ASSIGNMENT)).thenReturn(
                List.of(new ExamReference(10L, "A1", ExamPurpose.ASSIGNMENT)));
        when(assignments.submissionCountsForExam(10L, List.of(30L), List.of(21L)))
                .thenReturn(Optional.of(new SubmissionCounts(1, 1)), Optional.empty());

        assertThat(reader.authorizeCanonical(query, "assignment_submission_rate", List.of(), scope)).isTrue();
        assertThat(reader.authorizeCanonical(query, "assignment_submission_rate", List.of(), scope)).isFalse();
    }
}
