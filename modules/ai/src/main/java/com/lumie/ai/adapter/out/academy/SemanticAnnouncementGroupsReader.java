package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AnnouncementGroups;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.AnnouncementGroupsEvidence;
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
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticAnnouncementGroupsReader implements SemanticDomainReader {
    private static final String POPULATION = "announcement_groups";
    private final ClassService classes;
    private final ContentAssistantService content;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof AnnouncementGroups;
    }

    @Override
    public Class<AnnouncementGroupsEvidence> valueType(SemanticQuery query) {
        return AnnouncementGroupsEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof AnnouncementGroups impact) || impact.className() == null) {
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
        var query = (AnnouncementGroups) plan.query();
        if (query.className() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = impact(query.className());
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != AnnouncementGroupsOutcome.AMBIGUOUS && !value.academyTruncated() && !value.classTruncated());
    }

    private AnnouncementGroupsEvidence impact(String className) {
        var matches = classes.findExactAssistantClasses(
                TenantContextHolder.getRequiredTenant(), className, null);
        if (matches.totalCount() == 0) {
            return new AnnouncementGroupsEvidence(AnnouncementGroupsOutcome.NOT_FOUND, className, List.of(), List.of(), false, false);
        }
        if (matches.totalCount() != 1 || matches.classes().size() != 1) {
            return new AnnouncementGroupsEvidence(AnnouncementGroupsOutcome.AMBIGUOUS, className, List.of(), List.of(), false, false);
        }
        var classroom = matches.classes().getFirst();
        var groups = content.announcementGroups(classroom.id(), 50);
        return new AnnouncementGroupsEvidence(AnnouncementGroupsOutcome.FOUND, classroom.name(),
                groups.academyTitles(), groups.classTitles(), groups.academyTruncated(), groups.classTruncated());
    }

    @Override
    public String render(Result result) {
        var value = (AnnouncementGroupsEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 반을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 반이 여러 개라 어느 반인지 확인이 필요합니다.";
            case FOUND -> formatGroup("학원 전체 공지", value.academyTitles(), value.academyTruncated())
                    + "\n\n" + formatGroup(value.className() + "이 대상인 공지", value.classTitles(), value.classTruncated());
        };
    }

    private static String formatGroup(String title, List<String> notices, boolean truncated) {
        var text = new StringBuilder(title).append("\n");
        if (notices.isEmpty()) return text.append("해당 공지가 없습니다.").toString();
        for (String notice : notices) text.append("• ").append(notice).append("\n");
        if (truncated) text.append("조회 한도로 일부 공지만 표시합니다.");
        return text.toString().stripTrailing();
    }
}
