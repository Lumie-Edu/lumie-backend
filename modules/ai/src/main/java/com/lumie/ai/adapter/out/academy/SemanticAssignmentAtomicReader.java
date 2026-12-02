package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentAtomicRead;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SemanticAssignmentAtomicReader implements SemanticDomainReader {
    private static final String POPULATION = "assignment_atomic_read";
    private final AssignmentService assignments;

    @Override
    public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(AssignmentAtomicRead.class);
    }

    @Override
    public Class<? extends Values> valueType(SemanticQuery query) {
        return AssignmentAtomicEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        return Material.ready(POPULATION, List.of());
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references,
                                      AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty() && scope.complete()
                && Objects.equals(TenantContextHolder.getTenantId(), scope.tenantId())
                && List.of("OWNER", "MANAGER").contains(scope.role());
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || !(plan.query() instanceof AssignmentAtomicRead query) || query.missingField()!=null) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var now=Instant.now();
        var tenant=TenantContextHolder.getRequiredTenant();
        var id=query.assignmentId();
        AssignmentAtomicEvidence result;
        if (!assignments.hasChatbotAssignment(tenant,id)) {
            result=unavailable(AssignmentAtomicOutcome.NOT_AVAILABLE);
        } else {
            result=switch(query.operation()) {
                case RECIPIENT_COUNT -> new AssignmentAtomicEvidence(AssignmentAtomicOutcome.FOUND,
                        (long) assignments.getChatbotRecipientIds(tenant,id).size(),null,null,null,null,null);
                case CURRENT_SUBMISSIONS -> summary(assignments.getChatbotSubmissionSummary(tenant,id,null));
                case HISTORICAL_UNSUBMITTED -> query.asOf().isAfter(now)
                        ? unavailable(AssignmentAtomicOutcome.NO_HISTORY)
                        : assignments.getChatbotSubmissionHistory(tenant,id,query.asOf(),null)
                                .map(SemanticAssignmentAtomicReader::summary)
                                .orElseGet(() -> unavailable(AssignmentAtomicOutcome.NO_HISTORY));
                case SUBMISSION_SCORE -> score(tenant,id,query.studentId());
            };
        }
        return new Result(query.metric(),query,POPULATION,plan.resources(),result,scope,now,true);
    }

    private AssignmentAtomicEvidence score(String tenant,long id,long studentId) {
        if (!assignments.isChatbotRecipient(tenant,id,studentId)) {
            return unavailable(AssignmentAtomicOutcome.NO_SCORE);
        }
        return assignments.getChatbotSubmissionScore(tenant,id,studentId)
                .map(value -> new AssignmentAtomicEvidence(AssignmentAtomicOutcome.FOUND,
                        null,null,null,null,value.score(),value.examResultId()))
                .orElseGet(() -> unavailable(AssignmentAtomicOutcome.NO_SCORE));
    }

    private static AssignmentAtomicEvidence summary(AssignmentService.ChatbotSubmissionSummary value) {
        return new AssignmentAtomicEvidence(AssignmentAtomicOutcome.FOUND,value.recipientCount(),
                value.submittedCount(),value.percentage(),(long) value.unsubmittedStudentIds().size(),null,null);
    }

    private static AssignmentAtomicEvidence unavailable(AssignmentAtomicOutcome outcome) {
        return new AssignmentAtomicEvidence(outcome,null,null,null,null,null,null);
    }

    @Override
    public String render(Result result) {
        if (!(result.query() instanceof AssignmentAtomicRead query)
                || !(result.values() instanceof AssignmentAtomicEvidence value)) {
            throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        }
        return switch(value.outcome()) {
            case NOT_AVAILABLE -> "현재 학원에서 해당 과제를 확인할 수 없습니다.";
            case NO_HISTORY -> "그 기준 시각에 확인할 수 있는 제출 이력이 없습니다.";
            case NO_SCORE -> "해당 과제에서 학생의 저장된 제출 점수를 확인할 수 없습니다.";
            case FOUND -> switch(query.operation()) {
                case RECIPIENT_COUNT -> "과제의 고정 대상자는 " + value.recipientCount() + "명입니다.";
                case CURRENT_SUBMISSIONS -> "고정 대상 " + value.recipientCount() + "명 중 제출 "
                        + value.submittedCount() + "명, 미제출 " + value.unsubmittedCount() + "명입니다. "
                        + (value.percentage()==null ? "대상자가 없어 제출률은 없습니다."
                        : String.format(Locale.ROOT,"제출률은 %.2f%%입니다.",value.percentage()));
                case HISTORICAL_UNSUBMITTED -> "기준 시각 " + query.asOf() + "의 고정 대상 "
                        + value.recipientCount() + "명 중 미제출은 " + value.unsubmittedCount() + "명입니다.";
                case SUBMISSION_SCORE -> "저장된 제출 점수: "
                        + (value.score()==null ? "없음" : value.score()+"점")
                        + ". 연결 시험 결과 참조 ID: "
                        + (value.examResultId()==null ? "없음" : value.examResultId()) + ".";
            };
        };
    }
}
