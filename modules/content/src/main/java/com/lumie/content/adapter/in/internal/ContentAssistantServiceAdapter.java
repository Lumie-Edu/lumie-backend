package com.lumie.content.adapter.in.internal;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.content.api.ContentAssistantService;
import com.lumie.content.application.port.out.ContentAssistantPersistencePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ContentAssistantServiceAdapter implements ContentAssistantService {
    private final ContentAssistantPersistencePort content;

    @Override
    public List<Reference> findAnnouncements(String title) {
        return tenantContent().findAnnouncements(title);
    }

    @Override
    public Optional<Reference> announcement(long id) {
        return tenantContent().announcement(id);
    }

    @Override
    public Optional<Audience> announcementAudience(long id) {
        return tenantContent().announcementAudience(id);
    }

    @Override
    public List<String> classAnnouncementTitlesDuring(long classId, Instant from, Instant until, int limit) {
        if (classId < 1 || from == null || until == null || !from.isBefore(until) || limit < 1 || limit > 51) {
            throw new com.lumie.common.exception.BusinessException(com.lumie.common.exception.CommonErrorCode.INVALID_INPUT);
        }
        return tenantContent().classAnnouncementTitlesDuring(classId, from, until, limit);
    }

    @Override
    public List<Long> announcementTargetClassIds(long announcementId, int limit) {
        if (announcementId < 1 || limit < 1 || limit > 51) {
            throw new com.lumie.common.exception.BusinessException(com.lumie.common.exception.CommonErrorCode.INVALID_INPUT);
        }
        return tenantContent().announcementTargetClassIds(announcementId, limit);
    }

    @Override
    public AnnouncementGroups announcementGroups(long classId, int limit) {
        if (classId < 1 || limit < 1 || limit > 50) {
            throw new com.lumie.common.exception.BusinessException(com.lumie.common.exception.CommonErrorCode.INVALID_INPUT);
        }
        return tenantContent().announcementGroups(classId, limit);
    }

    @Override
    public ClassRemovalAnnouncementImpact classRemovalAnnouncementImpact(long classId) {
        return tenantContent().classRemovalAnnouncementImpact(classId);
    }

    @Override
    public OptionalLong announcementReaderCount(long id) {
        return tenantContent().announcementReaderCount(id);
    }

    @Override
    public List<QuestionAuthor> exactQuestionAuthors(String title) {
        return tenantContent().exactQuestionAuthors(title);
    }

    @Override
    public List<Reference> findQuestions(String title) {
        return tenantContent().findQuestions(title);
    }

    @Override
    public Optional<Reference> question(long id) {
        return tenantContent().question(id);
    }

    @Override
    public long unansweredCount(Instant before) {
        return tenantContent().unansweredCount(before);
    }

    @Override
    public UnansweredQuestions unanswered(Instant before, int limit) {
        return tenantContent().unanswered(before, limit);
    }

    @Override
    public Optional<QuestionStatus> questionStatus(long id) {
        return tenantContent().questionStatus(id);
    }

    @Override
    public Optional<Discussion> questionDiscussion(long id) {
        return tenantContent().questionDiscussion(id);
    }

    @Override
    public boolean hasLegacyQuestionCategory(String label) {
        return tenantContent().hasLegacyQuestionCategory(label);
    }

    @Override
    public List<Text> recentReviews(Instant since, int limit) {
        return tenantContent().recentReviews(since, limit);
    }

    @Override
    public Optional<Boolean> reviewPopup() {
        return tenantContent().reviewPopup();
    }

    private ContentAssistantPersistencePort tenantContent() {
        TenantContextHolder.getRequiredTenantId();
        return content;
    }
}
