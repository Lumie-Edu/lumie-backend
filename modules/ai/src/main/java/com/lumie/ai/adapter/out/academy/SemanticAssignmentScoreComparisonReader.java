package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentScoreComparison;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentScoreComparisonEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentScoreComparisonOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.student.api.StudentService;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticAssignmentScoreComparisonReader implements SemanticDomainReader {
    private static final String POPULATION = "assignment_score_comparison";
    private final ExamAssistantService exams;
    private final AuthService accounts;
    private final AssignmentService assignments;
    private final StudentService students;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof AssignmentScoreComparison;
    }

    @Override
    public Class<AssignmentScoreComparisonEvidence> valueType(SemanticQuery query) {
        return AssignmentScoreComparisonEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof AssignmentScoreComparison impact) || impact.studentName() == null) {
            throw new AiException(AiErrorCode.INVALID_TOOL);
        }
        return authorizeCanonical(query, POPULATION, List.of(), scope)
                ? Material.ready(POPULATION, List.of()) : Material.limited(null);
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population,
            List<CanonicalReference> references, AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty() && scope.complete()
                && ("OWNER".equals(scope.role()) || "MANAGER".equals(scope.role()));
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var query = (AssignmentScoreComparison) plan.query();
        if (query.studentName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = history(query);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != AssignmentScoreComparisonOutcome.AMBIGUOUS);
    }

    private AssignmentScoreComparisonEvidence history(AssignmentScoreComparison query) {
        if (query.assignmentName() == null) return unavailable(query, AssignmentScoreComparisonOutcome.MISSING_ASSIGNMENT);
        var examMatches = exams.findPurposeExams(query.assignmentName(), ExamPurpose.ASSIGNMENT);
        if (examMatches.size() != 1) return unavailable(query, examMatches.isEmpty()
                ? AssignmentScoreComparisonOutcome.NOT_FOUND : AssignmentScoreComparisonOutcome.AMBIGUOUS);
        var accountIds = accounts.findAccountIdsByDisplayName(query.studentName(), 1001);
        if (accountIds.size() > 1000) return unavailable(query, AssignmentScoreComparisonOutcome.AMBIGUOUS);
        var studentIds = students.findStudentIdsByAccountIds(accountIds, 2);
        if (studentIds.size() != 1) return unavailable(query, studentIds.isEmpty()
                ? AssignmentScoreComparisonOutcome.NOT_FOUND : AssignmentScoreComparisonOutcome.AMBIGUOUS);
        var exam = examMatches.getFirst();
        long studentId = studentIds.getFirst();
        var submission = assignments.submissionScoreForExam(exam.id(), studentId);
        if (submission.isEmpty()) return unavailable(query, AssignmentScoreComparisonOutcome.NOT_FOUND);
        var score = submission.orElseThrow();
        var official = score.examResultId() == null ? java.util.Optional.<Integer>empty()
                : exams.officialLinkedScore(exam.id(), studentId, score.examResultId());
        return new AssignmentScoreComparisonEvidence(
                official.isPresent() ? AssignmentScoreComparisonOutcome.VERIFIED : AssignmentScoreComparisonOutcome.UNVERIFIED_LINK,
                exam.name(), query.studentName(), score.score(), official.orElse(null));
    }

    private static AssignmentScoreComparisonEvidence unavailable(AssignmentScoreComparison query, AssignmentScoreComparisonOutcome outcome) {
        return new AssignmentScoreComparisonEvidence(outcome, query.assignmentName(), query.studentName(), null, null);
    }

    @Override
    public String render(Result result) {
        var value = (AssignmentScoreComparisonEvidence) result.values();
        return switch (value.outcome()) {
            case MISSING_ASSIGNMENT -> "어떤 과제인지 과제명을 알려 주세요. ‘<과제명> 과제에서 "
                    + value.studentName() + " 과제 점수랑 연결 시험 점수가 달라. 뭐가 공식이야?’처럼 물을 수 있습니다.";
            case NOT_FOUND -> "해당 과제의 학생 제출 기록을 찾지 못했습니다.";
            case AMBIGUOUS -> "이름이 같은 과제 또는 학생이 여러 개라 대상을 확인해 주세요.";
            case UNVERIFIED_LINK -> "같은 학생과 시험에 해당하는 공식 연결 결과를 확인할 수 없어 점수를 확정할 수 없습니다.";
            case VERIFIED -> {
                String task = value.assignmentScore() == null ? "과제 점수 기록은 없습니다."
                        : "과제 화면에 저장된 점수는 " + value.assignmentScore() + "점입니다.";
                yield value.assignmentName() + " 과제의 " + value.studentName()
                        + " 학생 공식 시험 점수는 " + value.officialExamScore() + "점입니다. " + task
                        + " 공식 시험 점수는 연결된 시험 결과 기록을 기준으로 합니다.";
            }
        };
    }
}
