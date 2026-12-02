package com.lumie.content.adapter.out.persistence;

import com.lumie.content.domain.entity.Announcement;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

interface ContentAssistantJpaRepository extends Repository<Announcement, Long> {
    interface ReferenceColumns {
        long getId();
        String getTitle();
    }

    interface UnansweredColumns extends ReferenceColumns {
        long getTotalCount();
    }

    interface AudienceColumns {
        String getScope();
        long getTargetCount();
    }

    interface ClassRemovalImpactColumns {
        long getLosingAllTargets();
        long getKeepingOtherTargets();
    }

    interface QuestionStatusColumns {
        boolean getAnswered();
        long getStudentComments();
        long getStaffComments();
    }

    interface ExcerptColumns {
        String getBody();
        boolean getTruncated();
    }

    interface ReviewColumns extends ExcerptColumns {
        String getTitle();
    }

    @Query(value = """
            select id, announcement_title as title from announcements
            where lower(announcement_title) = lower(:title) order by id limit 21
            """, nativeQuery = true)
    List<ReferenceColumns> findAnnouncements(@Param("title") String title);

    @Query(value = """
            select id, announcement_title as title from announcements where id = :id
            """, nativeQuery = true)
    Optional<ReferenceColumns> announcement(@Param("id") long id);

    @Query(value = """
            select a.audience_scope as scope,
                (select count(*) from announcement_class_targets t where t.announcement_id = a.id) as "targetCount"
            from announcements a where a.id = :id
            """, nativeQuery = true)
    Optional<AudienceColumns> announcementAudience(@Param("id") long id);

    @Query(value = """
            select count(*) filter (where not has_other_target) as "losingAllTargets",
                   count(*) filter (where has_other_target) as "keepingOtherTargets"
            from (
                select exists (
                    select 1 from announcement_class_targets other
                    where other.announcement_id = target.announcement_id
                      and other.tenant_id = target.tenant_id and other.class_id <> target.class_id
                ) as has_other_target
                from announcement_class_targets target
                join announcements a on a.id = target.announcement_id and a.tenant_id = target.tenant_id
                where target.class_id = :classId and a.audience_scope = :targetedScope
            ) affected
            """, nativeQuery = true)
    ClassRemovalImpactColumns classRemovalAnnouncementImpact(
            @Param("classId") long classId, @Param("targetedScope") String targetedScope);

    @Query(value = """
            select class_id from announcement_class_targets
            where announcement_id = :id order by class_id limit :limit
            """, nativeQuery = true)
    List<Long> announcementTargetClassIds(@Param("id") long announcementId, @Param("limit") int limit);

    @Query(value = """
            select a.announcement_title from announcements a
            where a.audience_scope = :scope order by a.created_at desc, a.id desc limit :limit
            """, nativeQuery = true)
    List<String> academyAnnouncementTitles(@Param("scope") String scope, @Param("limit") int limit);

    @Query(value = """
            select a.announcement_title from announcements a
            where a.audience_scope = :scope and exists (
                select 1 from announcement_class_targets t
                where t.announcement_id = a.id and t.tenant_id = a.tenant_id and t.class_id = :classId
            )
            order by a.created_at desc, a.id desc limit :limit
            """, nativeQuery = true)
    List<String> classAnnouncementTitles(@Param("scope") String scope,
            @Param("classId") long classId, @Param("limit") int limit);

    @Query(value = """
            select a.announcement_title from announcements a
            where a.audience_scope = 'TARGETED' and a.created_at >= :from and a.created_at < :until
              and exists (
                  select 1 from announcement_class_targets t
                  where t.announcement_id = a.id and t.tenant_id = a.tenant_id and t.class_id = :classId
              )
            order by a.created_at desc, a.id desc limit :limit
            """, nativeQuery = true)
    List<String> classAnnouncementTitlesDuring(@Param("classId") long classId, @Param("from") Instant from,
            @Param("until") Instant until, @Param("limit") int limit);

    @Query(value = """
            select (select count(distinct r.user_id) from announcement_reads r where r.announcement_id = a.id)
            from announcements a where a.id = :id
            """, nativeQuery = true)
    Optional<Long> announcementReaderCount(@Param("id") long id);

    @Query(value = """
            select qna_title as title, qna_user_id as "authorAccountId"
            from qna_boards where lower(qna_title) = lower(:title) order by id limit 2
            """, nativeQuery = true)
    List<QuestionAuthorColumns> exactQuestionAuthors(@Param("title") String title);

    interface QuestionAuthorColumns {
        String getTitle();
        Long getAuthorAccountId();
    }

    @Query(value = """
            select id, qna_title as title from qna_boards
            where lower(qna_title) = lower(:title) order by id limit 21
            """, nativeQuery = true)
    List<ReferenceColumns> findQuestions(@Param("title") String title);

    @Query(value = "select id, qna_title as title from qna_boards where id = :id", nativeQuery = true)
    Optional<ReferenceColumns> question(@Param("id") long id);

    @Query(value = "select count(*) from qna_boards where not is_answered and created_at < :before", nativeQuery = true)
    long unansweredCount(@Param("before") Instant before);

    @Query(value = """
            select id, qna_title as title, count(*) over () as "totalCount" from qna_boards
            where not is_answered and created_at < :before
            order by created_at, id limit :limit
            """, nativeQuery = true)
    List<UnansweredColumns> unanswered(@Param("before") Instant before, @Param("limit") int limit);

    @Query(value = """
            select q.is_answered as answered,
                (select count(*) from qna_comments c where c.qna_id = q.id and c.student_id is not null) as "studentComments",
                (select count(*) from qna_comments c where c.qna_id = q.id and c.student_id is null) as "staffComments"
            from qna_boards q where q.id = :id
            """, nativeQuery = true)
    Optional<QuestionStatusColumns> questionStatus(@Param("id") long id);

    @Query(value = """
            select left(qna_content, :maxChars) as body, char_length(qna_content) > :maxChars as truncated
            from qna_boards where id = :id
            """, nativeQuery = true)
    Optional<ExcerptColumns> questionExcerpt(@Param("id") long id, @Param("maxChars") int maxChars);

    @Query(value = """
            select left(comment_content, :maxChars) as body, char_length(comment_content) > :maxChars as truncated
            from qna_comments where qna_id = :id and student_id is null
            order by created_at, comment_content limit :limit
            """, nativeQuery = true)
    List<ExcerptColumns> staffAnswerExcerpts(@Param("id") long id, @Param("maxChars") int maxChars, @Param("limit") int limit);

    @Query(value = "select exists (select 1 from qna_boards where lower(category_name) = lower(:label))", nativeQuery = true)
    boolean hasLegacyQuestionCategory(@Param("label") String label);

    @Query(value = """
            select review_title as title, left(review_content, :maxChars) as body,
                char_length(review_content) > :maxChars as truncated
            from reviews where created_at >= :since order by created_at desc, id desc limit :limit
            """, nativeQuery = true)
    List<ReviewColumns> recentReviews(@Param("since") Instant since, @Param("limit") int limit, @Param("maxChars") int maxChars);

    @Query(value = "select is_review_popup_on from toggles limit 2", nativeQuery = true)
    List<Boolean> reviewPopups();
}
