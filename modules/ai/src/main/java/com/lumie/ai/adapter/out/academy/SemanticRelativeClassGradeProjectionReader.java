package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.RelativeClassGradeProjection;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassGradeEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassGradeOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import com.lumie.exam.api.ExamAssistantService.GradeOutcome;
import com.lumie.common.tenant.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticRelativeClassGradeProjectionReader implements SemanticDomainReader {
    private static final String POPULATION = "relative_class_grade_projection";
    private final ClassService classes;
    private final ExamAssistantService exams;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof RelativeClassGradeProjection;
    }

    @Override
    public Class<ClassGradeEvidence> valueType(SemanticQuery query) {
        return ClassGradeEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof RelativeClassGradeProjection impact) || (impact.className() == null || impact.examName() == null)) {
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
        var query = (RelativeClassGradeProjection) plan.query();
        if (query.className() == null || query.examName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = projection(query);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != ClassGradeOutcome.AMBIGUOUS && !value.truncated());
    }

    private ClassGradeEvidence projection(RelativeClassGradeProjection query) {
        var slug = TenantContextHolder.getRequiredTenant();
        var classesFound = classes.findExactAssistantClasses(slug, query.className(), null);
        if (classesFound.totalCount() == 0) return unavailable(query, ClassGradeOutcome.CLASS_NOT_FOUND);
        if (classesFound.totalCount() != 1 || classesFound.classes().size() != 1) {
            return unavailable(query, ClassGradeOutcome.AMBIGUOUS);
        }
        var classroom = classesFound.classes().getFirst();
        var examMatches = exams.findPurposeExams(query.examName(), ExamPurpose.EXAM_MANAGEMENT);
        if (examMatches.isEmpty()) return unavailable(query, ClassGradeOutcome.EXAM_NOT_FOUND);
        if (examMatches.size() != 1) return unavailable(query, ClassGradeOutcome.AMBIGUOUS);
        var exam = examMatches.getFirst();
        var cohort = classes.getAssistantCurrentCohort(slug, List.of(classroom.id()), null);
        return exams.classRelativeGradeProjection(exam.id(), query.scale(), cohort.studentIds())
                .map(result -> result.outcome() == GradeOutcome.AVAILABLE
                        ? new ClassGradeEvidence(ClassGradeOutcome.AVAILABLE, exam.name(), classroom.name(),
                                query.scale(), result.hypothetical(), result.truncated(), result.rows())
                        : unavailable(query, ClassGradeOutcome.NOT_GRADED))
                .orElseGet(() -> unavailable(query, ClassGradeOutcome.EXAM_NOT_FOUND));
    }

    private static ClassGradeEvidence unavailable(RelativeClassGradeProjection query, ClassGradeOutcome outcome) {
        return new ClassGradeEvidence(outcome, query.examName(), query.className(), query.scale(), false, false, List.of());
    }

    @Override
    public String render(Result result) {
        var value = (ClassGradeEvidence) result.values();
        return switch (value.outcome()) {
            case EXAM_NOT_FOUND -> "해당 이름의 공식 시험을 찾지 못했습니다.";
            case CLASS_NOT_FOUND -> "해당 이름의 반을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 시험이나 반이 여러 개라 대상을 확인해 주세요.";
            case NOT_GRADED -> "이 시험은 등급 산출 대상이 아닙니다.";
            case AVAILABLE -> renderGrades(value);
        };
    }

    private static String renderGrades(ClassGradeEvidence value) {
        var text = new StringBuilder(value.examName()).append(" 상대평가 ").append(value.scale()).append("등급")
                .append(value.hypothetical() ? " 시뮬레이션" : " 결과").append("입니다. 전체 공식 응시 결과로 등급을 계산하고 ")
                .append(value.className()).append("의 현재 수강생 결과만 표시합니다.");
        if (value.rows().isEmpty()) return text.append("\n해당 반의 공식 응시 결과는 없습니다.").toString();
        for (var row : value.rows()) {
            text.append("\n• ").append(row.score()).append("점 → ").append(row.grade()).append("등급 (")
                    .append(row.resultCount()).append("건)");
        }
        if (value.truncated()) text.append("\n조회 한도로 일부 점수만 표시합니다.");
        return text.toString();
    }
}
