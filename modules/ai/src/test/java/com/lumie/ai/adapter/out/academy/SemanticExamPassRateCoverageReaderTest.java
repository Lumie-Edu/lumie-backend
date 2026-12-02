package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery.ActiveCount;
import com.lumie.ai.application.dto.request.SemanticQuery.ExamPassRateCoverage;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamPassRateCoverageEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamPassRateCoverageOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.ExamPurpose;
import com.lumie.exam.api.ExamChatbotService.ExamReference;
import com.lumie.exam.api.ExamChatbotService.PassRateOutcome;
import com.lumie.exam.api.ExamChatbotService.PassRateSummary;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticExamPassRateCoverageReaderTest {
    private static final String POPULATION = "exam_pass_rate_coverage";
    private static final String EXAM_NAME = "기말고사";
    private static final long EXAM_ID = 19L;
    private static final ExamPassRateCoverage QUERY = new ExamPassRateCoverage(EXAM_NAME);
    private static final ExamReference EXAM = new ExamReference(EXAM_ID, EXAM_NAME, ExamPurpose.EXAM_MANAGEMENT);
    private final ExamChatbotService exams = mock(ExamChatbotService.class);
    private final AuthService accounts = mock(AuthService.class);
    private final SemanticExamPassRateCoverageReader reader = new SemanticExamPassRateCoverageReader(exams, accounts);
    private final AccessScope owner = scope("OWNER", true);

    @BeforeEach
    void ownerRole() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
    }

    @Test
    void prepareAndReadRejectUnauthorizedOrIncompleteScopesBeforeFetchingScores() {
        var state = SemanticConversationState.empty(0);
        assertThat(reader.prepare(QUERY, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(QUERY, 0, scope("MANAGER", true), state).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(QUERY, 0, scope("OWNER", false), state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(reader.prepare(QUERY, 0, scope("INSTRUCTOR", true), state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.prepare(new ActiveCount(true), 0, owner, state)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.prepare(new ExamPassRateCoverage(null), 0, owner, state)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.read(plan(), scope("INSTRUCTOR", true))).isInstanceOf(AiException.class);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.read(plan(), owner)).isInstanceOf(AiException.class);
        verifyNoInteractions(exams);
    }

    @Test
    void missingAndAmbiguousOfficialExamsNeverInventAnExpectedRoster() {
        var absent = reader.read(plan(), owner);
        assertThat(reader.render(absent)).contains("공식 시험을 찾지 못했습니다");
        assertThat(reader.render(absent)).doesNotContain("예정 응시자");
        when(exams.findPurposeExams(EXAM_NAME, ExamPurpose.EXAM_MANAGEMENT)).thenReturn(List.of(
                EXAM, new ExamReference(20L, EXAM_NAME, ExamPurpose.EXAM_MANAGEMENT)));
        var ambiguous = reader.read(plan(), owner);
        assertThat(ambiguous.complete()).isFalse();
        assertThat(reader.render(ambiguous)).contains("여러 개").doesNotContain("예정 응시자");
        when(exams.findPurposeExams(EXAM_NAME, ExamPurpose.EXAM_MANAGEMENT)).thenReturn(List.of(EXAM));
        assertThat(reader.render(reader.read(plan(), owner))).contains("공식 시험을 찾지 못했습니다");
        verify(exams).officialPassRate(EXAM_ID);
    }

    static Stream<Arguments> recordedOutcomes() {
        return Stream.of(
                Arguments.of(new PassRateSummary(PassRateOutcome.AVAILABLE, 3, 2), ExamPassRateCoverageOutcome.AVAILABLE,
                        "66.7%", "3건 중 2건 합격"),
                Arguments.of(new PassRateSummary(PassRateOutcome.NOT_PASS_FAIL, 0, 0), ExamPassRateCoverageOutcome.NOT_PASS_FAIL,
                        "P/NP 시험이 아니어서", "산정할 수 없습니다"),
                Arguments.of(new PassRateSummary(PassRateOutcome.NO_THRESHOLD, 0, 0), ExamPassRateCoverageOutcome.NO_THRESHOLD,
                        "저장된 합격 기준 점수가 없어", "산정할 수 없습니다"),
                Arguments.of(new PassRateSummary(PassRateOutcome.NO_RESULTS, 0, 0), ExamPassRateCoverageOutcome.NO_RESULTS,
                        "공식 응시 결과가 없어", "산정할 수 없습니다"));
    }

    @ParameterizedTest
    @MethodSource("recordedOutcomes")
    void usesOnlyRecordedResultsForPassRateAndSeparatelyReportsRosterAvailability(PassRateSummary summary,
            ExamPassRateCoverageOutcome outcome, String calculation, String basis) {
        when(exams.findPurposeExams(EXAM_NAME, ExamPurpose.EXAM_MANAGEMENT)).thenReturn(List.of(EXAM));
        when(exams.officialPassRate(EXAM_ID)).thenReturn(Optional.of(summary));
        Result result = reader.read(plan(), owner);
        assertThat(result.complete()).isTrue();
        assertThat(result.values()).isEqualTo(new ExamPassRateCoverageEvidence(
                outcome, EXAM_NAME, summary.resultCount(), summary.passingCount()));
        assertThat(reader.render(result)).contains(calculation, basis, "예정 응시자 명단이 저장되지 않아");
    }

    private ResolvedPlan plan() {
        return new ResolvedPlan(UUID.randomUUID(), 0, QUERY, List.of(), POPULATION, owner.stamp());
    }

    private static AccessScope scope(String role, boolean complete) {
        return new AccessScope(7L, 41L, role, List.of(), List.of(), complete);
    }
}
