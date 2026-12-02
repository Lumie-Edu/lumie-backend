package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AnnouncementTargetNames;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.AnnouncementTargetNamesEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AnnouncementTargetsOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.content.api.ContentAssistantService;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticAnnouncementTargetNamesReader implements SemanticDomainReader {
    private static final String POPULATION = "announcement_target_names";
    private final ClassService classes;
    private final ContentAssistantService content;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof AnnouncementTargetNames;
    }

    @Override
    public Class<AnnouncementTargetNamesEvidence> valueType(SemanticQuery query) {
        return AnnouncementTargetNamesEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof AnnouncementTargetNames impact) || impact.announcementName() == null) {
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
        var query = (AnnouncementTargetNames) plan.query();
        if (query.announcementName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = impact(query.announcementName());
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != AnnouncementTargetsOutcome.AMBIGUOUS && value.unresolvedClassCount() == 0);
    }

    private AnnouncementTargetNamesEvidence impact(String title) {
        var notices = content.findAnnouncements(title);
        if (notices.size() != 1) {
            return new AnnouncementTargetNamesEvidence(notices.isEmpty() ? AnnouncementTargetsOutcome.NOT_FOUND
                    : AnnouncementTargetsOutcome.AMBIGUOUS, title, 0, List.of(), 0);
        }
        var notice = notices.getFirst();
        var audience = content.announcementAudience(notice.id())
                .orElseThrow(() -> new AiException(AiErrorCode.INVALID_TOOL));
        if ("ALL".equals(audience.scope())) {
            return new AnnouncementTargetNamesEvidence(AnnouncementTargetsOutcome.ALL, notice.title(), 0, List.of(), 0);
        }
        var ids = content.announcementTargetClassIds(notice.id(), 50);
        var names = classes.assistantClassNames(ids).stream().map(ClassService.AssistantClassName::name).toList();
        return new AnnouncementTargetNamesEvidence(AnnouncementTargetsOutcome.TARGETED, notice.title(),
                audience.targetCount(), names, audience.targetCount() - names.size());
    }

    @Override
    public String render(Result result) {
        var value = (AnnouncementTargetNamesEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 공지를 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 제목의 공지가 여러 개라 어느 공지인지 확인해 주세요.";
            case ALL -> value.announcementName() + " 공지는 학원 전체 학생에게 공개됩니다.";
            case TARGETED -> {
                if (value.classCount() == 0) yield value.announcementName() + " 공지에 남은 대상 반이 없어 학생에게 공개되지 않습니다.";
                if (value.classNames().isEmpty()) yield value.announcementName()
                        + " 공지의 대상 반 " + value.classCount() + "개의 이름을 확인할 수 없습니다.";
                var text = new StringBuilder(value.announcementName()).append(" 공지의 공개 대상 반은 ")
                        .append(String.join(", ", value.classNames())).append("입니다.");
                if (value.unresolvedClassCount() > 0) {
                    text.append(" 표시할 수 없는 대상 반 ").append(value.unresolvedClassCount()).append("개가 있습니다.");
                }
                yield text.toString();
            }
        };
    }
}
