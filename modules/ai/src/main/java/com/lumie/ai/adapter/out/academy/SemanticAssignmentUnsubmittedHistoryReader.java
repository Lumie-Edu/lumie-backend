package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentUnsubmittedHistory;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentUnsubmittedHistoryEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentUnsubmittedHistoryOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.StudentAccountLink;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.stream.Collectors;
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
public class SemanticAssignmentUnsubmittedHistoryReader implements SemanticDomainReader {
    private static final String POPULATION = "assignment_unsubmitted_history";
    private final ExamAssistantService exams;
    private final AuthService accounts;
    private final AssignmentService assignments;
    private final StudentService students;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof AssignmentUnsubmittedHistory;
    }

    @Override
    public Class<AssignmentUnsubmittedHistoryEvidence> valueType(SemanticQuery query) {
        return AssignmentUnsubmittedHistoryEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof AssignmentUnsubmittedHistory impact) || impact.assignmentName() == null) {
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
        var query = (AssignmentUnsubmittedHistory) plan.query();
        if (query.assignmentName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = history(query);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != AssignmentUnsubmittedHistoryOutcome.AMBIGUOUS && !value.truncated() && value.namesUnavailable() == 0);
    }

    private static final DateTimeFormatter SEOUL_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'KST'").withZone(ZoneId.of("Asia/Seoul"));

    private AssignmentUnsubmittedHistoryEvidence history(AssignmentUnsubmittedHistory query) {
        if (query.asOf() == null) return unavailable(query, AssignmentUnsubmittedHistoryOutcome.MISSING_TIME);
        var examMatches = exams.findPurposeExams(query.assignmentName(), ExamPurpose.ASSIGNMENT);
        if (examMatches.size() != 1) return unavailable(query, examMatches.isEmpty()
                ? AssignmentUnsubmittedHistoryOutcome.NOT_FOUND : AssignmentUnsubmittedHistoryOutcome.AMBIGUOUS);
        var exam = examMatches.getFirst();
        return assignments.historicalUnsubmittedIdsForExam(exam.id(), query.asOf(), 51).map(ids -> {
            var page = ids.stream().limit(50).toList();
            var links = students.findAccountLinksByStudentIds(page).stream()
                    .collect(Collectors.toMap(StudentAccountLink::studentId, StudentAccountLink::userId));
            var names = accounts.getUserDisplayNames(links.values().stream().distinct().toList());
            var found = page.stream().map(links::get).filter(java.util.Objects::nonNull)
                    .map(names::get).filter(name -> name != null && !name.isBlank()).toList();
            return new AssignmentUnsubmittedHistoryEvidence(AssignmentUnsubmittedHistoryOutcome.FOUND,
                    exam.name(), query.asOf(), found, page.size() - found.size(), ids.size() > 50);
        }).orElseGet(() -> unavailable(query, AssignmentUnsubmittedHistoryOutcome.NO_HISTORY));
    }

    private static AssignmentUnsubmittedHistoryEvidence unavailable(
            AssignmentUnsubmittedHistory query, AssignmentUnsubmittedHistoryOutcome outcome) {
        return new AssignmentUnsubmittedHistoryEvidence(outcome, query.assignmentName(), query.asOf(), List.of(), 0, false);
    }

    @Override
    public String render(Result result) {
        var value = (AssignmentUnsubmittedHistoryEvidence) result.values();
        return switch (value.outcome()) {
            case MISSING_TIME -> "‘당시’의 기준 날짜와 시간을 알려 주세요. ‘" + value.assignmentName()
                    + " 과제 <날짜와 시간> 기준 미제출자는 누구였어?’처럼 물을 수 있습니다.";
            case NOT_FOUND -> "해당 이름의 과제를 찾지 못했습니다.";
            case AMBIGUOUS -> "이름이 같은 과제가 여러 개라 어느 과제인지 확인이 필요합니다.";
            case NO_HISTORY -> "그 시점의 과제 대상·제출 이력이 확인되지 않아 과거 미제출자를 산정할 수 없습니다.";
            case FOUND -> {
                var text = new StringBuilder(value.assignmentName()).append(" 과제의 ")
                        .append(SEOUL_TIME.format(value.asOf())).append(" 기준 미제출 명단입니다.");
                if (value.studentNames().isEmpty() && value.namesUnavailable() == 0) {
                    yield text.append(" 그 시점에 미제출자는 없었습니다.").toString();
                }
                if (!value.studentNames().isEmpty()) text.append("\n").append(String.join("\n", value.studentNames()));
                if (value.namesUnavailable() > 0) text.append("\n현재 이름 확인 불가 ").append(value.namesUnavailable()).append("명.");
                if (value.truncated()) text.append("\n조회 한도로 일부만 표시합니다.");
                yield text.toString();
            }
        };
    }
}
