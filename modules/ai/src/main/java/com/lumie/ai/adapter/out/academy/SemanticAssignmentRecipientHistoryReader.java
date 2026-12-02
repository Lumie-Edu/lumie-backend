package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentRecipientHistory;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentRecipientHistoryEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentRecipientOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.MembershipState;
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
public class SemanticAssignmentRecipientHistoryReader implements SemanticDomainReader {
    private static final String POPULATION = "assignment_recipient_history";
    private final ExamAssistantService exams;
    private final AuthService accounts;
    private final AssignmentService assignments;
    private final ClassService classes;
    private final StudentService students;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof AssignmentRecipientHistory;
    }

    @Override
    public Class<AssignmentRecipientHistoryEvidence> valueType(SemanticQuery query) {
        return AssignmentRecipientHistoryEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof AssignmentRecipientHistory impact) || (impact.assignmentName() == null || impact.studentName() == null)) {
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
        var query = (AssignmentRecipientHistory) plan.query();
        if (query.assignmentName() == null || query.studentName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = history(query);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != AssignmentRecipientOutcome.AMBIGUOUS);
    }

    private AssignmentRecipientHistoryEvidence history(AssignmentRecipientHistory query) {
        var examMatches = exams.findPurposeExams(query.assignmentName(), ExamPurpose.ASSIGNMENT);
        if (examMatches.size() != 1) return unavailable(query, examMatches.isEmpty()
                ? AssignmentRecipientOutcome.NOT_FOUND : AssignmentRecipientOutcome.AMBIGUOUS);
        var accountIds = accounts.findAccountIdsByDisplayName(query.studentName(), 1001);
        if (accountIds.size() > 1000) return unavailable(query, AssignmentRecipientOutcome.AMBIGUOUS);
        var studentIds = students.findStudentIdsByAccountIds(accountIds, 2);
        if (studentIds.size() != 1) return unavailable(query, studentIds.isEmpty()
                ? AssignmentRecipientOutcome.NOT_FOUND : AssignmentRecipientOutcome.AMBIGUOUS);
        var exam = examMatches.getFirst();
        long studentId = studentIds.getFirst();
        return assignments.recipientContextForExam(exam.id(), studentId).map(context ->
                new AssignmentRecipientHistoryEvidence(AssignmentRecipientOutcome.FOUND, exam.name(), query.studentName(),
                        context.storedRecipient(), !context.targetClassIds().isEmpty(),
                        classes.assistantMembershipState(studentId, context.targetClassIds())))
                .orElseGet(() -> unavailable(query, AssignmentRecipientOutcome.NOT_FOUND));
    }

    private static AssignmentRecipientHistoryEvidence unavailable(AssignmentRecipientHistory query, AssignmentRecipientOutcome outcome) {
        return new AssignmentRecipientHistoryEvidence(outcome, query.assignmentName(), query.studentName(),
                false, false, MembershipState.NO_CURRENT_MEMBERSHIP);
    }

    @Override
    public String render(Result result) {
        var value = (AssignmentRecipientHistoryEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 과제 또는 학생을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 과제나 학생이 여러 개라 대상을 확인해 주세요.";
            case FOUND -> renderMembership(value);
        };
    }

    private static String renderMembership(AssignmentRecipientHistoryEvidence value) {
        String target = value.studentName() + " 학생은 " + value.assignmentName() + " 과제의 저장된 대상자 명단에 ";
        if (!value.storedRecipient()) return target + "없습니다.";
        String current = !value.hasClassTargets() ? "이 과제에는 지정된 대상 반이 없습니다."
                : switch (value.membership()) {
                    case CURRENT -> "이 과제의 대상 반에서 현재 수강 중입니다.";
                    case WITHDRAWN -> "이 과제의 대상 반에서 퇴반한 기록이 확인됩니다.";
                    case NO_CURRENT_MEMBERSHIP -> "이 과제의 대상 반에서 현재 수강 중인 기록은 없습니다.";
                };
        return target + "남아 있습니다. " + current
                + "\n과제 제출 명단은 과제에 저장된 대상자 기록을 사용합니다. 현재 반 소속이 바뀌어도 기존 과제 기록은 유지됩니다.";
    }
}
