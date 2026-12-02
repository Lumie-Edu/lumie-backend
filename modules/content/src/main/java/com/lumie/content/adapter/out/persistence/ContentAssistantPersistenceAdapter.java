package com.lumie.content.adapter.out.persistence;

import com.lumie.content.api.ContentAssistantService.*;
import com.lumie.content.application.port.out.ContentAssistantPersistencePort;
import com.lumie.content.domain.exception.ContentErrorCode;
import com.lumie.content.domain.vo.AnnouncementAudienceScope;
import com.lumie.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

@Repository
@RequiredArgsConstructor
public class ContentAssistantPersistenceAdapter implements ContentAssistantPersistencePort {
    private static final int EXCERPT_CHARS = 600;
    private static final int MAX_ANSWERS = 5;
    private final ContentAssistantJpaRepository repository;

    @Override
    public List<Reference> findAnnouncements(String title) {
        return repository.findAnnouncements(title).stream().map(ContentAssistantPersistenceAdapter::reference).toList();
    }

    @Override
    public Optional<Reference> announcement(long id) {
        return repository.announcement(id).map(ContentAssistantPersistenceAdapter::reference);
    }

    @Override
    public Optional<Audience> announcementAudience(long id) {
        return repository.announcementAudience(id).map(row -> new Audience(row.getScope(), row.getTargetCount()));
    }

    @Override
    public List<String> classAnnouncementTitlesDuring(long classId, Instant from, Instant until, int limit) {
        return repository.classAnnouncementTitlesDuring(classId, from, until, limit);
    }

    @Override
    public List<Long> announcementTargetClassIds(long announcementId, int limit) {
        return repository.announcementTargetClassIds(announcementId, limit);
    }

    @Override
    public AnnouncementGroups announcementGroups(long classId, int limit) {
        var academy = repository.academyAnnouncementTitles(AnnouncementAudienceScope.ALL.name(), limit + 1);
        var classroom = repository.classAnnouncementTitles(AnnouncementAudienceScope.TARGETED.name(), classId, limit + 1);
        return new AnnouncementGroups(academy.stream().limit(limit).toList(),
                classroom.stream().limit(limit).toList(), academy.size() > limit, classroom.size() > limit);
    }

    @Override
    public ClassRemovalAnnouncementImpact classRemovalAnnouncementImpact(long classId) {
        var impact = repository.classRemovalAnnouncementImpact(classId, AnnouncementAudienceScope.TARGETED.name());
        return new ClassRemovalAnnouncementImpact(impact.getLosingAllTargets(), impact.getKeepingOtherTargets());
    }

    @Override
    public OptionalLong announcementReaderCount(long id) {
        return repository.announcementReaderCount(id).map(OptionalLong::of).orElseGet(OptionalLong::empty);
    }

    @Override
    public List<QuestionAuthor> exactQuestionAuthors(String title) {
        return repository.exactQuestionAuthors(title).stream()
                .map(row -> new QuestionAuthor(row.getTitle(), row.getAuthorAccountId())).toList();
    }

    @Override
    public List<Reference> findQuestions(String title) {
        return repository.findQuestions(title).stream().map(ContentAssistantPersistenceAdapter::reference).toList();
    }

    @Override
    public Optional<Reference> question(long id) {
        return repository.question(id).map(ContentAssistantPersistenceAdapter::reference);
    }

    @Override
    public long unansweredCount(Instant before) {
        return repository.unansweredCount(before);
    }

    @Override
    public UnansweredQuestions unanswered(Instant before, int limit) {
        var matches = repository.unanswered(before, limit);
        long total = matches.isEmpty() ? 0 : matches.getFirst().getTotalCount();
        return new UnansweredQuestions(matches.stream().map(ContentAssistantPersistenceAdapter::reference).toList(), total);
    }

    @Override
    public Optional<QuestionStatus> questionStatus(long id) {
        return repository.questionStatus(id)
                .map(row -> new QuestionStatus(row.getAnswered(), row.getStudentComments(), row.getStaffComments()));
    }

    @Override
    public Optional<Discussion> questionDiscussion(long id) {
        return repository.questionExcerpt(id, EXCERPT_CHARS).map(question -> {
            var answers = repository.staffAnswerExcerpts(id, EXCERPT_CHARS, MAX_ANSWERS + 1);
            return new Discussion(question.getBody(), answers.stream()
                    .limit(MAX_ANSWERS)
                    .map(ContentAssistantJpaRepository.ExcerptColumns::getBody)
                    .toList(), question.getTruncated() || answers.size() > MAX_ANSWERS
                    || answers.stream().anyMatch(ContentAssistantJpaRepository.ExcerptColumns::getTruncated));
        });
    }

    @Override
    public boolean hasLegacyQuestionCategory(String label) {
        return repository.hasLegacyQuestionCategory(label);
    }

    @Override
    public List<Text> recentReviews(Instant since, int limit) {
        return repository.recentReviews(since, limit, EXCERPT_CHARS).stream()
                .map(row -> new Text(row.getTitle(), row.getBody(), row.getTruncated())).toList();
    }

    @Override
    public Optional<Boolean> reviewPopup() {
        var popups = repository.reviewPopups();
        if (popups.size() > 1) throw new BusinessException(ContentErrorCode.REVIEW_POPUP_SETTING_AMBIGUOUS);
        return popups.stream().findFirst();
    }

    private static Reference reference(ContentAssistantJpaRepository.ReferenceColumns row) {
        return new Reference(row.getId(), row.getTitle());
    }
}
