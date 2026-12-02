package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.service.SemanticReferenceResolver;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.content.api.ContentChatbotService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SemanticContentReader implements SemanticDomainReader {
    private static final int MAX_MATCHES = 20;
    private static final int MAX_QUESTIONS = 20;
    private static final int MAX_REVIEWS = 5;
    private static final int RECENT_REVIEW_DAYS = 30;

    private final ContentChatbotService content;
    private final SemanticReferenceResolver resolver;

    private enum Operation {
        ANNOUNCEMENT_AUDIENCE("announcement_audience", ContentAudience.class, Slot.ANNOUNCEMENT, Kind.ANNOUNCEMENT),
        ANNOUNCEMENT_READERS("announcement_readers", Count.class, Slot.ANNOUNCEMENT, Kind.ANNOUNCEMENT),
        QNA_UNANSWERED("unanswered_qna", ContentQnaList.class),
        QNA_UNANSWERED_COUNT("unanswered_qna", Count.class),
        QNA_ANSWER_STATUS("qna_answer_status", ContentQnaStatus.class, Slot.QNA, Kind.QNA),
        QNA_DISCUSSION("qna_discussion", ContentText.class, Slot.QNA, Kind.QNA),
        QNA_CATEGORY("qna_category_policy", ContentPolicy.class),
        RECENT_REVIEWS("recent_reviews", ContentText.class),
        REVIEW_POPUP("review_popup_setting", ContentPopup.class),
        REVIEW_ACADEMY_SCOPE("review_academy_scope", ContentPolicy.class),
        REVIEW_RATING("review_rating_policy", ContentPolicy.class),
        REVIEW_DELETE_GUARD("review_delete_policy", ContentPolicy.class),
        ANNOUNCEMENT_DRAFT("announcement_draft", ContentText.class);

        final String population;
        final Class<? extends Values> valueType;
        final Slot slot;
        final Kind kind;

        Operation(String population, Class<? extends Values> valueType) {
            this(population, valueType, null, null);
        }

        Operation(String population, Class<? extends Values> valueType, Slot slot, Kind kind) {
            this.population = population;
            this.valueType = valueType;
            this.slot = slot;
            this.kind = kind;
        }
    }

    @Override
    public Set<Class<? extends SemanticQuery>> queryTypes() {
        return Set.of(SemanticQuery.AnnouncementAudience.class, SemanticQuery.AnnouncementReaderCount.class, SemanticQuery.QnaUnanswered.class,
                SemanticQuery.QnaAnswerStatus.class, SemanticQuery.QnaSummary.class, SemanticQuery.QnaCategory.class,
                SemanticQuery.RecentReviews.class, SemanticQuery.ReviewPopup.class, SemanticQuery.ReviewAcademyScope.class,
                SemanticQuery.ReviewAverageRating.class, SemanticQuery.ReviewDeleteGuard.class, SemanticQuery.AnnouncementDraft.class);
    }

    @Override
    public Class<? extends Values> valueType(SemanticQuery query) {
        return requireOperation(query).valueType;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        var operation = requireOperation(query);
        if (!canReadAcademyWide(scope)) return Material.limited(null);
        if (operation == Operation.ANNOUNCEMENT_DRAFT && ((SemanticQuery.AnnouncementDraft) query).title() == null) {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
        }
        if (operation == Operation.QNA_CATEGORY && ((SemanticQuery.QnaCategory) query).label() == null) {
            throw new AiException(AiErrorCode.SEMANTIC_REQUEST_INVALID);
        }
        if (operation.kind == null) return Material.ready(operation.population, List.of());
        var slot = new PendingSlot(taskIndex, operation.slot, 0);
        var matches = resolver.resolve(target(query), slot, operation.kind, false, state, name -> {
            var candidates = operation.kind == Kind.ANNOUNCEMENT ? content.findAnnouncements(name) : content.findQuestions(name);
            return new SemanticReferenceResolver.Matches(candidates.stream().limit(MAX_MATCHES)
                    .map(reference -> resource(operation.kind, reference)).toList(), candidates.size() <= MAX_MATCHES);
        }, reference -> find(operation.kind, reference.id()).map(found -> resource(operation.kind, found)));
        return matches.unresolved() == null
                ? Material.ready(operation.population, matches.resources().stream().map(resource -> new Binding(slot, resource)).toList())
                : matches.unresolved();
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references, AccessScope scope) {
        var operation = operation(query);
        if (operation == null || !operation.population.equals(population) || !canReadAcademyWide(scope)) return false;
        if (operation.kind == null) return references.isEmpty();
        return references.size() == 1 && authorizeReference(query, references.getFirst(), scope);
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        var operation = operation(query);
        return operation != null && operation.kind == reference.kind() && canReadAcademyWide(scope)
                && find(operation.kind, reference.id()).isPresent();
    }

    @Override
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope)) throw denied();
        var query = plan.query();
        var operation = requireOperation(query);
        var now = Instant.now();
        long id = operation.kind == null ? 0 : plan.resources().getFirst().resource().id();
        Values values = switch (operation) {
            case ANNOUNCEMENT_AUDIENCE -> content.announcementAudience(id)
                    .map(row -> new ContentAudience(row.scope(), row.targetCount())).orElseThrow(SemanticContentReader::denied);
            case ANNOUNCEMENT_READERS -> new Count(content.announcementReaderCount(id).orElseThrow(SemanticContentReader::denied));
            case QNA_UNANSWERED -> unanswered((SemanticQuery.QnaUnanswered) query, now);
            case QNA_UNANSWERED_COUNT -> new Count(content.unansweredCount(unansweredCutoff((SemanticQuery.QnaUnanswered) query, now)));
            case QNA_ANSWER_STATUS -> content.questionStatus(id)
                    .map(row -> new ContentQnaStatus(row.answered(), row.studentComments(), row.staffComments()))
                    .orElseThrow(SemanticContentReader::denied);
            case QNA_DISCUSSION -> discussion(id, plan.resources().getFirst().resource().label());
            case QNA_CATEGORY -> new ContentPolicy(content.hasLegacyQuestionCategory(((SemanticQuery.QnaCategory) query).label())
                    ? ContentPolicyCode.LEGACY_LABEL : ContentPolicyCode.NO_CATEGORY_TAXONOMY);
            case RECENT_REVIEWS -> recentReviews(now);
            case REVIEW_ACADEMY_SCOPE -> new ContentPolicy(ContentPolicyCode.ACADEMY_SCOPED_REVIEW_SETTINGS);
            case REVIEW_POPUP -> new ContentPopup(content.reviewPopup().orElse(null));
            case REVIEW_RATING -> new ContentPolicy(ContentPolicyCode.NO_STRUCTURED_RATING);
            case REVIEW_DELETE_GUARD -> new ContentPolicy(ContentPolicyCode.DELETE_REQUIRES_EXPLICIT_SELECTION);
            case ANNOUNCEMENT_DRAFT -> {
                var draft = (SemanticQuery.AnnouncementDraft) query;
                yield new ContentText(draft.title(), List.of(draft.body()), false);
            }
        };
        return new Result(query.metric(), query, plan.population(), plan.resources(), values, scope, now, true);
    }

    @Override
    public String render(Result result) {
        var query = result.query();
        var operation = requireOperation(query);
        if (!operation.valueType.isInstance(result.values())) throw mismatch();
        return switch (operation) {
            case ANNOUNCEMENT_AUDIENCE -> renderAudience(targetName(result), (ContentAudience) result.values());
            case ANNOUNCEMENT_READERS -> targetName(result) + " 공지를 읽은 학생은 고유 열람 기록 기준으로 "
                    + ((Count) result.values()).count() + "명입니다.";
            case QNA_UNANSWERED -> renderQuestions((SemanticQuery.QnaUnanswered) query, (ContentQnaList) result.values());
            case QNA_UNANSWERED_COUNT -> questionPopulation((SemanticQuery.QnaUnanswered) query)
                    + "은 " + ((Count) result.values()).count() + "건입니다.";
            case QNA_ANSWER_STATUS -> renderQuestionStatus(targetName(result), (ContentQnaStatus) result.values());
            case QNA_DISCUSSION -> renderDiscussion((ContentText) result.values());
            case QNA_CATEGORY -> renderCategory((SemanticQuery.QnaCategory) query, (ContentPolicy) result.values());
            case RECENT_REVIEWS -> renderReviews((ContentText) result.values());
            case REVIEW_ACADEMY_SCOPE -> "리뷰 기능의 팝업 같은 설정은 학원마다 관리합니다. "
                    + "현재 대화의 조회 권한은 우리 학원에만 적용되므로 다른 학원의 이용 여부나 설정이 같은지는 확인할 수 없습니다.";
            case REVIEW_POPUP -> renderPopup((ContentPopup) result.values());
            case REVIEW_RATING -> "리뷰에는 별점이나 숫자 평점이 저장되지 않아 평균 평점을 계산할 수 없습니다.";
            case REVIEW_DELETE_GUARD -> "‘불만 리뷰’라는 기준만으로는 삭제할 리뷰를 확정할 수 없습니다. 리뷰 제목이나 대상을 확인해 주세요. 삭제된 리뷰는 없습니다.";
            case ANNOUNCEMENT_DRAFT -> renderDraft((ContentText) result.values());
        };
    }

    private ContentQnaList unanswered(SemanticQuery.QnaUnanswered query, Instant now) {
        var cutoff = unansweredCutoff(query, now);
        var matching = content.unanswered(cutoff, MAX_QUESTIONS);
        return new ContentQnaList(matching.questions().stream().map(ContentChatbotService.Reference::title).toList(), matching.totalCount());
    }

    private ContentText discussion(long id, String title) {
        var discussion = content.questionDiscussion(id).orElseThrow(SemanticContentReader::denied);
        var excerpts = new ArrayList<String>();
        excerpts.add(discussion.question());
        excerpts.addAll(discussion.answers());
        return new ContentText(title, excerpts, discussion.truncated());
    }

    private ContentText recentReviews(Instant now) {
        var reviews = content.recentReviews(now.minus(RECENT_REVIEW_DAYS, ChronoUnit.DAYS), MAX_REVIEWS + 1);
        var excerpts = reviews.stream().limit(MAX_REVIEWS)
                .map(review -> review.title() + " · " + review.body()).toList();
        return new ContentText("최근 " + RECENT_REVIEW_DAYS + "일 리뷰", excerpts,
                reviews.size() > MAX_REVIEWS || reviews.stream().anyMatch(ContentChatbotService.Text::truncated));
    }

    private static Instant unansweredCutoff(SemanticQuery.QnaUnanswered query, Instant now) {
        return query.minAgeHours() == null ? now : now.minus(query.minAgeHours(), ChronoUnit.HOURS);
    }

    private static String questionPopulation(SemanticQuery.QnaUnanswered query) {
        return query.minAgeHours() == null ? "미답변 질문" : query.minAgeHours() + "시간 넘게 답변을 기다린 질문";
    }

    private static String renderAudience(String title, ContentAudience audience) {
        if ("ALL".equals(audience.audienceScope())) return title + " 공지는 전체 학생에게 공개됩니다.";
        if (audience.targetedClassCount() == 0) {
            return title + " 공지는 대상 반 한정(TARGETED)이고 남은 대상 반이 0개이므로 전체 학생에게 공개되지 않습니다.";
        }
        return title + " 공지는 대상 반 " + audience.targetedClassCount() + "개에 한정되며 전체 학생에게 공개되지 않습니다.";
    }

    private static String renderQuestions(SemanticQuery.QnaUnanswered query, ContentQnaList questions) {
        var text = questionPopulation(query) + "은 " + questions.totalCount() + "건입니다.";
        if (questions.titles().isEmpty()) return text;
        return text + (questions.totalCount() > questions.titles().size() ? " 먼저 확인한 질문" : "") + "\n"
                + questions.titles().stream().map(title -> "- " + title).collect(Collectors.joining("\n"));
    }

    private static String renderQuestionStatus(String title, ContentQnaStatus status) {
        return title + "의 상태는 " + (status.answered() ? "답변 완료" : "미답변") + "입니다. 학생 댓글 "
                + status.studentComments() + "개, 직원 댓글 " + status.staffComments()
                + "개가 있습니다. 학생 댓글은 답변 완료로 바꾸지 않으며 직원 댓글이 답변 완료 처리됩니다.";
    }

    private static String renderDiscussion(ContentText text) {
        var answers = text.excerpts().subList(1, text.excerpts().size());
        return text.title() + " 질문 요약: " + text.excerpts().getFirst()
                + "\n직원 답변: " + (answers.isEmpty() ? "등록된 직원 답변이 없습니다." : String.join("\n", answers))
                + (text.truncated() ? "\n분량 제한으로 일부 내용만 표시했습니다." : "");
    }

    private static String renderCategory(SemanticQuery.QnaCategory query, ContentPolicy policy) {
        return "‘" + query.label() + "’"
                + (policy.code() == ContentPolicyCode.LEGACY_LABEL ? "은 이전 시스템에서 가져온 자유 형식 라벨입니다."
                        : "에 일치하는 이전 시스템 라벨을 확인하지 못했습니다.")
                + " 현재 질문 게시판에는 공식 카테고리나 하위 분류 체계가 없습니다.";
    }

    private static String renderReviews(ContentText text) {
        if (text.excerpts().isEmpty()) return text.title() + "가 없습니다.";
        return text.title() + " 요약\n" + text.excerpts().stream().map(review -> "- " + review).collect(Collectors.joining("\n"))
                + (text.truncated() ? "\n최신 리뷰 중 일부만 표시했습니다." : "");
    }

    private static String renderPopup(ContentPopup popup) {
        if (popup.enabled() == null) return "현재 학원에 저장된 리뷰 팝업 설정이 없습니다. 새 설정은 저장하지 않았습니다.";
        return "현재 학원의 리뷰 팝업 설정은 " + (popup.enabled() ? "켜져 있습니다." : "꺼져 있습니다.");
    }

    private static String renderDraft(ContentText draft) {
        return "전체 학생 공지 초안입니다. 아직 게시하지 않았습니다.\n제목: " + draft.title()
                + "\n본문: " + draft.excerpts().getFirst() + "\n초안을 그만두려면 ‘취소’라고 입력해 주세요.";
    }

    private Optional<ContentChatbotService.Reference> find(Kind kind, long id) {
        return kind == Kind.ANNOUNCEMENT ? content.announcement(id) : content.question(id);
    }

    private static Resource resource(Kind kind, ContentChatbotService.Reference reference) {
        return new Resource(kind, reference.id(), reference.title(), List.of());
    }

    private static String targetName(Result result) {
        return result.resources().getFirst().resource().label();
    }

    private static boolean canReadAcademyWide(AccessScope scope) {
        return "OWNER".equals(scope.role()) || "MANAGER".equals(scope.role());
    }

    private static SemanticQuery.Target target(SemanticQuery query) {
        return switch (query) {
            case SemanticQuery.AnnouncementAudience audience -> audience.announcement();
            case SemanticQuery.AnnouncementReaderCount readers -> readers.announcement();
            case SemanticQuery.QnaAnswerStatus status -> status.question();
            case SemanticQuery.QnaSummary summary -> summary.question();
            default -> throw mismatch();
        };
    }

    private static Operation requireOperation(SemanticQuery query) {
        var operation = operation(query);
        if (operation == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        return operation;
    }

    private static Operation operation(SemanticQuery query) {
        return switch (query) {
            case SemanticQuery.AnnouncementAudience ignored -> Operation.ANNOUNCEMENT_AUDIENCE;
            case SemanticQuery.AnnouncementReaderCount ignored -> Operation.ANNOUNCEMENT_READERS;
            case SemanticQuery.QnaUnanswered unanswered -> Boolean.TRUE.equals(unanswered.countOnly())
                    ? Operation.QNA_UNANSWERED_COUNT : Operation.QNA_UNANSWERED;
            case SemanticQuery.QnaAnswerStatus ignored -> Operation.QNA_ANSWER_STATUS;
            case SemanticQuery.QnaSummary ignored -> Operation.QNA_DISCUSSION;
            case SemanticQuery.QnaCategory ignored -> Operation.QNA_CATEGORY;
            case SemanticQuery.RecentReviews ignored -> Operation.RECENT_REVIEWS;
            case SemanticQuery.ReviewPopup ignored -> Operation.REVIEW_POPUP;
            case SemanticQuery.ReviewAcademyScope ignored -> Operation.REVIEW_ACADEMY_SCOPE;
            case SemanticQuery.ReviewAverageRating ignored -> Operation.REVIEW_RATING;
            case SemanticQuery.ReviewDeleteGuard ignored -> Operation.REVIEW_DELETE_GUARD;
            case SemanticQuery.AnnouncementDraft ignored -> Operation.ANNOUNCEMENT_DRAFT;
            default -> null;
        };
    }

    private static AiException denied() {
        return new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
    }

    private static AiException mismatch() {
        return new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
    }
}
