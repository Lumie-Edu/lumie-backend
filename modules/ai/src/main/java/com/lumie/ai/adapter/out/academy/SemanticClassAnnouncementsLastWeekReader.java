package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassAnnouncementsLastWeek;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassAnnouncementsLastWeekEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AnnouncementGroupsOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.content.api.ContentAssistantService;
import com.lumie.common.tenant.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.DayOfWeek;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticClassAnnouncementsLastWeekReader implements SemanticDomainReader {
    private static final String POPULATION = "class_announcements_last_week";
    private final ClassService classes;
    private final ContentAssistantService content;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ClassAnnouncementsLastWeek;
    }

    @Override
    public Class<ClassAnnouncementsLastWeekEvidence> valueType(SemanticQuery query) {
        return ClassAnnouncementsLastWeekEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ClassAnnouncementsLastWeek impact) || impact.className() == null) {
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
        var query = (ClassAnnouncementsLastWeek) plan.query();
        if (query.className() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var now = Instant.now();
        var value = impact(query.className(), now);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, now,
                value.outcome() != AnnouncementGroupsOutcome.AMBIGUOUS && !value.truncated());
    }

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private ClassAnnouncementsLastWeekEvidence impact(String className, Instant now) {
        LocalDate end = now.atZone(SEOUL).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate start = end.minusWeeks(1);
        var matches = classes.findExactAssistantClasses(TenantContextHolder.getRequiredTenant(), className, null);
        if (matches.totalCount() != 1 || matches.classes().size() != 1) {
            return new ClassAnnouncementsLastWeekEvidence(matches.totalCount() == 0
                    ? AnnouncementGroupsOutcome.NOT_FOUND : AnnouncementGroupsOutcome.AMBIGUOUS,
                    className, start, end, List.of(), false);
        }
        var classroom = matches.classes().getFirst();
        var titles = content.classAnnouncementTitlesDuring(classroom.id(),
                start.atStartOfDay(SEOUL).toInstant(), end.atStartOfDay(SEOUL).toInstant(), 51);
        return new ClassAnnouncementsLastWeekEvidence(AnnouncementGroupsOutcome.FOUND,
                classroom.name(), start, end, titles.stream().limit(50).toList(), titles.size() > 50);
    }

    @Override
    public String render(Result result) {
        var value = (ClassAnnouncementsLastWeekEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 반을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 반이 여러 개라 어느 반인지 확인이 필요합니다.";
            case FOUND -> {
                var text = new StringBuilder("지난주(").append(value.fromDate()).append("~")
                        .append(value.untilDate().minusDays(1)).append(", 한국 시간)에 게시된 ")
                        .append(value.className()).append(" 대상 공지입니다.");
                if (value.titles().isEmpty()) yield text.append(" 해당 공지가 없습니다.").toString();
                for (String title : value.titles()) text.append("\n• ").append(title);
                if (value.truncated()) text.append("\n조회 한도로 일부 공지만 표시합니다.");
                yield text.toString();
            }
        };
    }
}
