package com.lumie.content.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** Current-tenant Content projections. Authorization belongs to the calling feature. */
public interface ContentAssistantService {
    List<Reference> findAnnouncements(String title);
    Optional<Reference> announcement(long id);
    Optional<Audience> announcementAudience(long id);

    /**
     * Counts targeted announcements by remaining audience if this class link is removed.
     * Class removal cascades only the target links. The announcements and their scopes remain.
     */
    ClassRemovalAnnouncementImpact classRemovalAnnouncementImpact(long classId);
    AnnouncementGroups announcementGroups(long classId, int limit);
    List<Long> announcementTargetClassIds(long announcementId, int limit);
    List<String> classAnnouncementTitlesDuring(long classId, Instant from, Instant until, int limit);

    record AnnouncementGroups(List<String> academyTitles, List<String> classTitles,
            boolean academyTruncated, boolean classTruncated) {
        public AnnouncementGroups {
            academyTitles = List.copyOf(academyTitles);
            classTitles = List.copyOf(classTitles);
        }
    }
    OptionalLong announcementReaderCount(long id);
    List<QuestionAuthor> exactQuestionAuthors(String title);
    record QuestionAuthor(String title, Long authorAccountId) {}
    List<Reference> findQuestions(String title);
    Optional<Reference> question(long id);
    long unansweredCount(Instant before);
    UnansweredQuestions unanswered(Instant before, int limit);
    Optional<QuestionStatus> questionStatus(long id);
    Optional<Discussion> questionDiscussion(long id);
    boolean hasLegacyQuestionCategory(String label);
    List<Text> recentReviews(Instant since, int limit);
    Optional<Boolean> reviewPopup();

    record Reference(long id, String title) {}
    record UnansweredQuestions(List<Reference> questions, long totalCount) {
        public UnansweredQuestions { questions = List.copyOf(questions); }
    }
    record Audience(String scope, long targetCount) {}
    record ClassRemovalAnnouncementImpact(long losingAllTargets, long keepingOtherTargets) {}
    record QuestionStatus(boolean answered, long studentComments, long staffComments) {}
    record Discussion(String question, List<String> answers, boolean truncated) {
        public Discussion { answers = List.copyOf(answers); }
    }
    record Text(String title, String body, boolean truncated) {}
}
