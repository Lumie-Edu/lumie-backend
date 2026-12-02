package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.StudentWithdrawals;
import com.lumie.ai.application.dto.response.SemanticExecution.WithdrawalRow;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.common.util.ReportingTime;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.Withdrawal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

@Component
public class SemanticStudentWithdrawalReader implements SemanticDomainReader {
    private static final String POPULATION = "student_withdrawal_events_this_month";
    private static final DateTimeFormatter KST =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'KST'").withZone(ReportingTime.ZONE);
    private final StudentService students;
    private final AuthService accounts;
    private final int pageSize;

    public SemanticStudentWithdrawalReader(StudentService students, AuthService accounts,
            @Value("${lumie.ai.academy-assistant.page-size:50}") int pageSize) {
        if (pageSize < 1 || pageSize > 50) throw new IllegalArgumentException("Invalid assistant page size");
        this.students = students;
        this.accounts = accounts;
        this.pageSize = pageSize;
    }

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof SemanticQuery.WithdrawalsThisMonth;
    }

    @Override
    public Class<StudentWithdrawals> valueType(SemanticQuery query) {
        return StudentWithdrawals.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        return authorizeCanonical(query, POPULATION, List.of(), scope)
                ? Material.ready(POPULATION, List.of()) : Material.limited(null);
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> targets,
            AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && targets.isEmpty() && scope.complete()
                && ("OWNER".equals(scope.role()) || "MANAGER".equals(scope.role()));
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var asOf = Instant.now();
        var monthStart = YearMonth.from(asOf.atZone(ReportingTime.ZONE)).atDay(1)
                .atStartOfDay(ReportingTime.ZONE).toInstant();
        var history = students.findAssistantWithdrawals(monthStart, asOf, pageSize + 1);
        var displayed = history.events().stream().limit(pageSize).toList();
        var names = accounts.getUserDisplayNames(displayed.stream().map(Withdrawal::userId).distinct().toList());
        var rows = displayed.stream()
                .map(event -> new WithdrawalRow(event.studentId(), names.get(event.userId()), event.withdrawnAt()))
                .toList();
        boolean fullMonthCovered = !history.coveredFrom().isAfter(monthStart);
        boolean truncated = history.events().size() > pageSize;
        var values = new StudentWithdrawals(rows, history.coveredFrom(), fullMonthCovered, truncated);
        boolean complete = fullMonthCovered && !truncated && rows.stream().noneMatch(row -> row.studentName() == null);
        return new Result(plan.query().metric(), plan.query(), POPULATION, List.of(), values, scope, asOf, complete);
    }

    @Override
    public String render(Result result) {
        var evidence = (StudentWithdrawals) result.values();
        var rows = evidence.withdrawals();
        String text = rows.isEmpty() ? "기록된 이번 달 퇴원 이력이 없습니다."
                : "이번 달 퇴원 기록\n" + rows.stream()
                        .map(row -> (row.studentName() == null ? "이름 미확인" : row.studentName())
                                + " · " + KST.format(row.withdrawnAt()))
                        .collect(Collectors.joining("\n"));
        if (!evidence.fullMonthCovered()) {
            text += "\n퇴원 기록은 " + KST.format(evidence.coveredFrom()) + "부터 확인할 수 있습니다.";
        }
        if (evidence.truncated()) text += "\n가장 이른 기록 " + rows.size() + "건만 표시합니다.";
        return text;
    }
}
