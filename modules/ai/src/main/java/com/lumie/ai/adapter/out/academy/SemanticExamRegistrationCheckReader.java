package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ExamRegistrationCheck;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamRegistrationEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamRegistrationOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.auth.api.AuthService.AccountPhoneLink;
import com.lumie.common.util.PhoneNumberUtils;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import com.lumie.exam.api.ExamAssistantService.UnlinkedResultIdentity;
import com.lumie.student.api.StudentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class SemanticExamRegistrationCheckReader implements SemanticDomainReader {
    private static final String POPULATION = "exam_registration_check";
    private static final int MAX_UNLINKED_RESULTS = 1000;
    private final ExamAssistantService exams;
    private final StudentService students;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ExamRegistrationCheck;
    }

    @Override
    public Class<ExamRegistrationEvidence> valueType(SemanticQuery query) {
        return ExamRegistrationEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ExamRegistrationCheck impact) || impact.examName() == null) {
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
        var query = (ExamRegistrationCheck) plan.query();
        if (query.examName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = registrations(query.examName());
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != ExamRegistrationOutcome.AMBIGUOUS && !value.truncated());
    }

    private ExamRegistrationEvidence registrations(String examName) {
        var matches = exams.findPurposeExams(examName, ExamPurpose.EXAM_MANAGEMENT);
        if (matches.size() != 1) {
            var outcome = matches.isEmpty() ? ExamRegistrationOutcome.NOT_FOUND : ExamRegistrationOutcome.AMBIGUOUS;
            return new ExamRegistrationEvidence(outcome, examName, 0, 0, 0, false);
        }
        var exam = matches.getFirst();
        var rows = exams.unlinkedResultIdentities(exam.id(), MAX_UNLINKED_RESULTS + 1);
        var candidates = rows.stream().limit(MAX_UNLINKED_RESULTS)
                .map(SemanticExamRegistrationCheckReader::usablePhone).toList();
        var phones = candidates.stream().filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        var accountLinks = accounts.findAccountLinksByPhones(phones);
        var byPhone = accountLinks.stream().collect(Collectors.groupingBy(AccountPhoneLink::phone));
        var registered = Set.copyOf(students.findRegisteredAccountIds(
                accountLinks.stream().map(AccountPhoneLink::accountId).distinct().toList()));

        long registeredButUnlinked = 0;
        long noRegistrationMatch = 0;
        long uncertain = 0;
        for (String phone : candidates) {
            var links = phone == null ? List.<AccountPhoneLink>of() : byPhone.getOrDefault(phone, List.of());
            if (phone == null) {
                uncertain++;
            } else if (links.isEmpty()) {
                noRegistrationMatch++;
            } else if (links.size() == 1 && registered.contains(links.getFirst().accountId())) {
                registeredButUnlinked++;
            } else {
                uncertain++;
            }
        }
        return new ExamRegistrationEvidence(ExamRegistrationOutcome.FOUND, exam.name(), registeredButUnlinked,
                noRegistrationMatch, uncertain, rows.size() > MAX_UNLINKED_RESULTS);
    }

    private static String usablePhone(UnlinkedResultIdentity row) {
        var phone = row.phone();
        if (row.studentDeleted() || !PhoneNumberUtils.isValidStudentPhone(phone)
                || !phone.matches("[0-9() +.\\-]+")) return null;
        return PhoneNumberUtils.toDigits(phone);
    }

    @Override
    public String render(Result result) {
        var value = (ExamRegistrationEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 공식 시험을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 공식 시험이 여러 개라 어느 시험인지 확인이 필요합니다.";
            case FOUND -> renderFound(value);
        };
    }

    private String renderFound(ExamRegistrationEvidence value) {
        long reviewed = value.registeredButUnlinked() + value.noRegistrationMatch() + value.uncertain();
        if (reviewed == 0) return value.examName() + " 공식 응시 기록에서 학생 ID가 비어 있는 건은 없습니다.";
        var answer = new StringBuilder(value.examName()).append(" 시험에서 학생 ID가 비어 있는 응시 기록 ")
                .append(reviewed).append("건을 대조했습니다.");
        if (value.noRegistrationMatch() > 0) {
            answer.append("\n• 현재 학원 등록 기록과 일치하지 않는 응시 기록은 ")
                    .append(value.noRegistrationMatch()).append("건입니다.");
        } else {
            answer.append("\n• 대조 범위에서 미등록으로 확인된 응시 기록은 없습니다.");
        }
        answer.append("\n• 학생 등록은 확인됐지만 시험에 연결되지 않은 기록은 ")
                .append(value.registeredButUnlinked()).append("건입니다. 퇴원 학생 기록도 등록 이력에 포함합니다.");
        if (value.uncertain() > 0) {
            answer.append("\n• 식별 정보 부족, 삭제 이력 또는 계정과 학생 기록의 불일치로 판단을 보류한 기록은 ")
                    .append(value.uncertain()).append("건입니다.");
        }
        if (value.truncated()) answer.append("\n조회 한도 때문에 나머지 기록은 확인하지 못했습니다.");
        return answer.toString();
    }
}
