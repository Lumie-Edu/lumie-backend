package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentRecipientEligibility;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentRecipientEligibilityEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentEligibilityOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.MembershipState;
import com.lumie.common.tenant.TenantContextHolder;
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
public class SemanticAssignmentRecipientEligibilityReader implements SemanticDomainReader {
    private static final String POPULATION = "assignment_recipient_eligibility";
    private final ExamAssistantService exams;
    private final AuthService accounts;
    private final AssignmentService assignments;
    private final ClassService classes;
    private final StudentService students;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof AssignmentRecipientEligibility;
    }

    @Override
    public Class<AssignmentRecipientEligibilityEvidence> valueType(SemanticQuery query) {
        return AssignmentRecipientEligibilityEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof AssignmentRecipientEligibility impact) || (impact.className() == null || impact.studentName() == null)) {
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
        var query = (AssignmentRecipientEligibility) plan.query();
        if (query.className() == null || query.studentName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = history(query);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != AssignmentEligibilityOutcome.AMBIGUOUS);
    }

    private AssignmentRecipientEligibilityEvidence history(AssignmentRecipientEligibility query) {
        if (query.assignmentName() == null) return unavailable(query, AssignmentEligibilityOutcome.MISSING_ASSIGNMENT);
        var examMatches = exams.findPurposeExams(query.assignmentName(), ExamPurpose.ASSIGNMENT);
        if (examMatches.size() != 1) return unavailable(query, examMatches.isEmpty()
                ? AssignmentEligibilityOutcome.NOT_FOUND : AssignmentEligibilityOutcome.AMBIGUOUS);
        var matches = classes.findExactAssistantClasses(TenantContextHolder.getRequiredTenant(), query.className(), null);
        if (matches.totalCount() == 0) return unavailable(query, AssignmentEligibilityOutcome.NOT_FOUND);
        if (matches.totalCount() != 1 || matches.classes().size() != 1) return unavailable(query, AssignmentEligibilityOutcome.AMBIGUOUS);
        var accountIds = accounts.findAccountIdsByDisplayName(query.studentName(), 1001);
        if (accountIds.size() > 1000) return unavailable(query, AssignmentEligibilityOutcome.AMBIGUOUS);
        var studentIds = students.findStudentIdsByAccountIds(accountIds, 2);
        if (studentIds.size() != 1) return unavailable(query, studentIds.isEmpty()
                ? AssignmentEligibilityOutcome.NOT_FOUND : AssignmentEligibilityOutcome.AMBIGUOUS);
        var classroom = matches.classes().getFirst();
        var exam = examMatches.getFirst();
        long studentId = studentIds.getFirst();
        boolean current = classes.assistantMembershipState(studentId, List.of(classroom.id())) == MembershipState.CURRENT;
        return assignments.recipientContextForExam(exam.id(), studentId).map(context ->
                new AssignmentRecipientEligibilityEvidence(AssignmentEligibilityOutcome.FOUND,
                        exam.name(), query.studentName(), classroom.name(), current, context.storedRecipient()))
                .orElseGet(() -> unavailable(query, AssignmentEligibilityOutcome.NOT_FOUND));
    }

    private static AssignmentRecipientEligibilityEvidence unavailable(
            AssignmentRecipientEligibility query, AssignmentEligibilityOutcome outcome) {
        return new AssignmentRecipientEligibilityEvidence(outcome, query.assignmentName(), query.studentName(),
                query.className(), false, false);
    }

    @Override
    public String render(Result result) {
        var value = (AssignmentRecipientEligibilityEvidence) result.values();
        return switch (value.outcome()) {
            case MISSING_ASSIGNMENT -> "어떤 과제인지 과제명을 알려 주세요. ‘<과제명> 과제에서 " + value.className()
                    + "에 들어온 " + value.studentName() + "도 과제 대상이야?’라고 물을 수 있습니다.";
            case NOT_FOUND -> "해당 과제, 반 또는 학생을 찾지 못했습니다.";
            case AMBIGUOUS -> "이름이 같은 대상이 여러 개라 과제, 반 또는 학생을 확인해 주세요.";
            case FOUND -> {
                String enrollment = value.currentMember() ? "현재 수강 중입니다." : "현재 수강하는 기록은 없습니다.";
                String recipient = value.storedRecipient() ? "포함되어 있습니다." : "포함되어 있지 않습니다.";
                yield "%s 학생은 %s에서 %s\n%s 과제의 저장된 대상자 명단에는 %s"
                        .formatted(value.studentName(), value.className(), enrollment, value.assignmentName(), recipient);
            }
        };
    }
}
