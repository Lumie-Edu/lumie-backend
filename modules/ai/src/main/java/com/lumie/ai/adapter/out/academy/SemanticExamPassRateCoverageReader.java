package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ExamPassRateCoverage;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamPassRateCoverageEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamPassRateCoverageOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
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
public class SemanticExamPassRateCoverageReader implements SemanticDomainReader {
    private static final String POPULATION = "exam_pass_rate_coverage";
    private final ExamAssistantService exams;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ExamPassRateCoverage;
    }

    @Override
    public Class<ExamPassRateCoverageEvidence> valueType(SemanticQuery query) {
        return ExamPassRateCoverageEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ExamPassRateCoverage impact) || impact.examName() == null) {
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
        var query = (ExamPassRateCoverage) plan.query();
        if (query.examName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = passRate(query.examName());
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != ExamPassRateCoverageOutcome.AMBIGUOUS);
    }

    private ExamPassRateCoverageEvidence passRate(String examName) {
        var matches = exams.findPurposeExams(examName, ExamPurpose.EXAM_MANAGEMENT);
        if (matches.isEmpty()) return unavailable(ExamPassRateCoverageOutcome.NOT_FOUND, examName);
        if (matches.size() != 1) return unavailable(ExamPassRateCoverageOutcome.AMBIGUOUS, examName);
        var exam = matches.getFirst();
        return exams.officialPassRate(exam.id()).map(stats -> {
            var outcome = switch (stats.outcome()) {
                case AVAILABLE -> ExamPassRateCoverageOutcome.AVAILABLE;
                case NO_RESULTS -> ExamPassRateCoverageOutcome.NO_RESULTS;
                case NO_THRESHOLD -> ExamPassRateCoverageOutcome.NO_THRESHOLD;
                case NOT_PASS_FAIL -> ExamPassRateCoverageOutcome.NOT_PASS_FAIL;
            };
            return new ExamPassRateCoverageEvidence(outcome, exam.name(), stats.resultCount(), stats.passingCount());
        }).orElseGet(() -> unavailable(ExamPassRateCoverageOutcome.NOT_FOUND, examName));
    }

    private static ExamPassRateCoverageEvidence unavailable(ExamPassRateCoverageOutcome outcome, String name) {
        return new ExamPassRateCoverageEvidence(outcome, name, 0, 0);
    }

    @Override
    public String render(Result result) {
        var value = (ExamPassRateCoverageEvidence) result.values();
        String text = switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 공식 시험을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 공식 시험이 여러 개라 어느 시험인지 확인이 필요합니다.";
            case NOT_PASS_FAIL -> "이 시험은 P/NP 시험이 아니어서 P/NP 합격률을 산정할 수 없습니다.";
            case NO_THRESHOLD -> "저장된 합격 기준 점수가 없어 합격률을 산정할 수 없습니다.";
            case NO_RESULTS -> "공식 응시 결과가 없어 합격률을 산정할 수 없습니다.";
            case AVAILABLE -> {
                var percent = java.math.BigDecimal.valueOf(
                        Math.round(1000.0 * value.passingCount() / value.resultCount()), 1);
                yield "%s의 공식 응시 결과 기준 합격률은 %s%%입니다. (%d건 중 %d건 합격)"
                        .formatted(value.examName(), percent, value.resultCount(), value.passingCount());
            }
        };
        if (value.outcome() == ExamPassRateCoverageOutcome.NOT_FOUND
                || value.outcome() == ExamPassRateCoverageOutcome.AMBIGUOUS) return text;
        return text + "\n미제출 인원은 이 시험에 예정 응시자 명단이 저장되지 않아 산정할 수 없습니다.";
    }
}
