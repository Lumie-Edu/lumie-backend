package com.lumie.content.application.port.out;

import com.lumie.content.api.ContentAssistantService.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** Read projections only, scoped by the transaction's tenant policy. */
public interface ContentAssistantPersistencePort {
    List<Reference> findAnnouncements(String title);
    Optional<Reference> announcement(long id);
    Optional<Audience> announcementAudience(long id);
    ClassRemovalAnnouncementImpact classRemovalAnnouncementImpact(long classId);
    AnnouncementGroups announcementGroups(long classId, int limit);
    List<Long> announcementTargetClassIds(long announcementId, int limit);
    List<String> classAnnouncementTitlesDuring(long classId, Instant from, Instant until, int limit);
    OptionalLong announcementReaderCount(long id);
    List<QuestionAuthor> exactQuestionAuthors(String title);
    List<Reference> findQuestions(String title);
    Optional<Reference> question(long id);
    long unansweredCount(Instant before);
    UnansweredQuestions unanswered(Instant before, int limit);
    Optional<QuestionStatus> questionStatus(long id);
    Optional<Discussion> questionDiscussion(long id);
    boolean hasLegacyQuestionCategory(String label);
    List<Text> recentReviews(Instant since, int limit);
    Optional<Boolean> reviewPopup();
}
