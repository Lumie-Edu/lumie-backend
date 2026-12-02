package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery.ReportGenerationPreview;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportGenerationPreviewEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportPreviewOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.service.ChatbotReportTargets;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.ExamPurpose;
import com.lumie.exam.api.ExamChatbotService.ExamReference;
import com.lumie.exam.api.ExamReportRequestService;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.StudentAccountLink;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticReportPreviewReaderTest {
    private static final String POPULATION = "report_generation_preview";
    private static final String EXAM = "기말고사";
    private static final long EXAM_ID = 21L;
    private static final ExamReference EXAM_ROW = new ExamReference(EXAM_ID, EXAM, ExamPurpose.EXAM_MANAGEMENT);
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final AuthService auth = mock(AuthService.class);
    private final ExamChatbotService exams = mock(ExamChatbotService.class);
    private final ExamReportRequestService requests = mock(ExamReportRequestService.class);
    private final StudentService students = mock(StudentService.class);
    private final SemanticReportGenerationPreviewReader reader =
            new SemanticReportGenerationPreviewReader(new ChatbotReportTargets(exams, requests, students), auth);
    private final ReportGenerationPreview query = new ReportGenerationPreview(EXAM);

    @Test
    void authorizationIsRecheckedBeforeResolvingTheOfficialExam() {
        var current = SemanticConversationState.empty(0);
        assertThat(reader.prepare(query, 0, owner, current).resolution()).isEqualTo(Resolution.READY);
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true);
        assertThat(reader.prepare(query, 0, instructor, current).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.prepare(new ReportGenerationPreview(null), 0, owner, current))
                .isInstanceOf(AiException.class);
        when(auth.getActiveUserRole(41L)).thenReturn(Optional.of("MANAGER"));
        assertThatThrownBy(this::preview).isInstanceOf(AiException.class);
        verifyNoInteractions(exams, requests, students);
    }

    @Test
    void unknownOrAmbiguousExamDoesNotDiscloseAnExamRoster() {
        authorize();
        verifyUnavailable(ReportPreviewOutcome.NOT_FOUND, "공식 시험을 찾지 못했습니다");
        when(exams.findPurposeExams(EXAM, ExamPurpose.EXAM_MANAGEMENT))
                .thenReturn(List.of(EXAM_ROW, new ExamReference(22L, EXAM, ExamPurpose.EXAM_MANAGEMENT)));
        verifyUnavailable(ReportPreviewOutcome.AMBIGUOUS, "여러 개");
        verifyNoInteractions(requests, students);
    }

    @Test
    void largeAndUnlinkedRostersDoNotAcquireApprovalTargets() {
        authorize();
        when(exams.findPurposeExams(EXAM, ExamPurpose.EXAM_MANAGEMENT)).thenReturn(List.of(EXAM_ROW));
        when(requests.reportStudentIds(EXAM_ID, 1001)).thenReturn(
                LongStream.rangeClosed(1, 1001).boxed().toList(), List.of(31L));
        verifyUnavailable(ReportPreviewOutcome.LIMIT_EXCEEDED, "한도를 넘었습니다");
        verifyNoInteractions(students);
        verifyUnavailable(ReportPreviewOutcome.NO_STUDENTS, "학생과 연결된 공식 응시 결과가 없어");
        verify(requests, never()).queueReport(anyLong(), anyList());
    }

    @Test
    void previewBindsTheOfficialExamAndChangesWhenTheRegisteredRosterChanges() {
        authorize();
        when(exams.findPurposeExams(EXAM, ExamPurpose.EXAM_MANAGEMENT)).thenReturn(List.of(EXAM_ROW));
        when(requests.reportStudentIds(EXAM_ID, 1001)).thenReturn(List.of(31L, 32L));
        when(students.findAccountLinksByStudentIds(List.of(31L, 32L))).thenReturn(
                List.of(new StudentAccountLink(31L, 101L)),
                List.of(new StudentAccountLink(32L, 102L)));
        Result first = preview();
        Result second = preview();
        assertThat(first.complete()).isTrue();
        assertThat(second.complete()).isTrue();
        var firstEvidence = (ReportGenerationPreviewEvidence) first.values();
        var secondEvidence = (ReportGenerationPreviewEvidence) second.values();
        assertThat(firstEvidence.studentCount()).isOne();
        assertThat(secondEvidence.studentCount()).isOne();
        assertThat(firstEvidence.target().examId()).isEqualTo(EXAM_ID);
        assertThat(secondEvidence.target().studentFingerprint()).isNotEqualTo(firstEvidence.target().studentFingerprint());
        assertThat(reader.render(first)).contains(EXAM, "학생 1명", "생성할 준비");
        verify(requests, never()).queueReport(anyLong(), anyList());
    }

    private void authorize() {
        when(auth.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
    }

    private Result preview() {
        return reader.read(new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), POPULATION, owner.stamp()), owner);
    }

    private void verifyUnavailable(ReportPreviewOutcome outcome, String message) {
        var result = preview();
        assertThat(result.complete()).isFalse();
        assertThat(result.values()).isEqualTo(new ReportGenerationPreviewEvidence(outcome, EXAM, 0, null));
        assertThat(reader.render(result)).contains(message);
    }
}
