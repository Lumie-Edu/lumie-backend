package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand.Action;
import com.lumie.ai.application.dto.request.SemanticPendingField;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.ClarificationField;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Template;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.common.exception.BusinessException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SemanticAnswerRendererTest {
    @Test void aFactAnswerRequiresEvidenceEvenAtTheRenderingBoundary() {
        var renderer=new SemanticAnswerRenderer(result -> {throw new AssertionError("No formatter may be invoked without facts");});
        var document=new Document(2,1,"0".repeat(64),UUID.randomUUID(),0,"fixture-prepared",List.of(),List.of(),null,null,List.of());
        assertThatThrownBy(() -> renderer.render(document,Template.EVIDENCE,List.of())).isInstanceOf(BusinessException.class);
    }


    private final Instant asOf = Instant.parse("2026-12-01T04:00:00Z");
    private final AccessScope owner = new AccessScope(7, 41, "OWNER", List.of(), List.of(), true);
    private final SemanticAnswerRenderer renderer = new SemanticAnswerRenderer(result -> "확인된 조회 결과");

    @Test
    void onlySelectionNoticesExposeChoiceHandles() {
        var target = new PendingSlot(0, Slot.STUDENT, 0);
        var duplicate = new SemanticQuery.FindStudent(new SemanticQuery.StudentTarget("테스트 학생", false, null));
        var first = new Choice("candidate-one", new Resource(Kind.STUDENT, 15, "테스트 학생", List.of("A반")));
        var second = new Choice("candidate-two", new Resource(Kind.STUDENT, 16, "테스트 학생", List.of("B반")));
        var select = new Notice(0, Resolution.SELECTION, target, List.of(first, second), owner, duplicate);
        var answer = renderer.render(document(List.of(), List.of(select)), Template.CLARIFICATION, List.of());
        assertThat(answer.templateCode()).isEqualTo("clarification");
        assertThat(answer.choices()).extracting(ChoiceView::handle).containsExactly("candidate-one", "candidate-two");
        var askClass = new Notice(0, Resolution.MISSING, target, List.of(), owner, duplicate);
        var followUp = renderer.render(document(List.of(), List.of(askClass)), Template.CLARIFICATION, List.of());
        assertThat(followUp.text()).contains("같은 이름", "학생의 반");
        assertThat(followUp.choices()).isNull();
    }

    @Test
    void exhaustedPagesAndPermissionLimitsRetainTheLimitedOutcome() {
        var query = new SemanticQuery.ActiveList(true, 0);
        var noPage = new Notice(0, Resolution.EXHAUSTED, null, List.of(), owner, query);
        var inaccessible = new Notice(0, Resolution.LIMITED, null, List.of(), owner, query);
        var answer = renderer.render(document(List.of(), List.of(noPage, inaccessible)), Template.LIMITED, List.of());
        assertThat(answer.templateCode()).isEqualTo("limited");
        assertThat(answer.text()).contains("페이지가 없습니다", "현재 권한");
        assertThat(answer.items()).isNull();
    }

    @Test
    void asksForThePendingConditionAndNeverReturnsFactsForAClarification() {
        for (var field : SemanticPendingField.values()) {
            var answer = renderer.conditionClarification(field);
            assertThat(answer.templateCode()).isEqualTo("clarification");
            assertThat(answer.text()).isNotBlank();
            assertThat(answer.items()).isNull();
            assertThat(answer.count()).isNull();
        }
        assertThat(renderer.conditionClarification(SemanticPendingField.SCORE).text()).contains("원점수");
        assertThat(renderer.conditionClarification(SemanticPendingField.ASSIGNMENT_AS_OF).text()).contains("시간대");
        assertThat(renderer.conditionClarification(SemanticPendingField.AUTH_READ_DETAIL).text()).contains("역할", "표시 이름");
        var generic = renderer.clarification(List.of(
                ClarificationField.TARGET, ClarificationField.PERIOD, ClarificationField.CONDITION));
        assertThat(generic.text()).contains("대상", "조회 기간", "조회 조건");
    }

    @Test
    void marksMissingIndependentFactsAndKeepsTheOldestEvidenceTime() {
        var classQuery = new SemanticQuery.ClassMembers(null, 0);
        var count = new SemanticQuery.ActiveCount(true);
        var firstPlan = new ResolvedPlan(UUID.randomUUID(), 0, count, List.of(), "active_students", owner.stamp());
        var secondPlan = new ResolvedPlan(UUID.randomUUID(), 1, classQuery, List.of(), "class_members", owner.stamp());
        var fact = new Result(count.metric(), count, firstPlan.population(), List.of(), new Count(3), owner, asOf, true);
        var first = new Evidence(UUID.randomUUID().toString(), firstPlan.id(), "first", 0, fact);

        var unavailable = renderer.render(document(List.of(first), List.of()), Template.UNAVAILABLE,
                List.of(firstPlan, secondPlan));
        assertThat(unavailable.count()).isEqualTo(3);
        assertThat(unavailable.text()).contains("조회하지 못한 항목", "반 수강 명단");
        assertThat(unavailable.asOf()).isEqualTo(asOf);

        var roster = new Students(List.of(), 0, 0, 0, 50, false, false);
        var secondFact = new Result(classQuery.metric(), classQuery, secondPlan.population(), List.of(),
                roster, owner, asOf.minusSeconds(60), true);
        var second = new Evidence(UUID.randomUUID().toString(), secondPlan.id(), "second", 1, secondFact);
        var multiple = renderer.render(document(List.of(first, second), List.of()), Template.EVIDENCE,
                List.of(firstPlan, secondPlan));
        assertThat(multiple.asOf()).isEqualTo(asOf.minusSeconds(60));
        assertThat(multiple.scope()).isEqualTo("multiple_read_facts");
        assertThat(multiple.count()).isNull();
    }

    @Test
    void exposesAWriteConfirmationOnlyForAnUnambiguousCompletePreview() {
        var query = new SemanticQuery.ClassCancellationNoticePreview("A반");
        var previewId = UUID.randomUUID();
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), "class_cancellation_notice_preview", owner.stamp());
        var date = LocalDate.of(2026, 12, 2);
        var target = new ClassCancellationNoticeTarget(15L, "A반", date, "제목", "내용");
        var ready = new ClassCancellationNoticeEvidence(ClassCancellationNoticeOutcome.READY, "A반", date, target);
        var result = new Result(query.metric(), query, plan.population(), List.of(), ready, owner, asOf, true);
        var preview = new Evidence(previewId.toString(), plan.id(), "preview", 0, result);
        var confirm = Action.PUBLISH_ANNOUNCEMENT.message(previewId);
        assertThat(renderer.render(document(List.of(preview), List.of()), Template.EVIDENCE, List.of(plan)).text())
                .contains(confirm);
        var limited = new Notice(1, Resolution.LIMITED, null, List.of(), owner, query);
        assertThat(renderer.render(document(List.of(preview), List.of(limited)), Template.EVIDENCE, List.of(plan)).text())
                .doesNotContain(confirm);
        assertThat(renderer.render(document(List.of(preview), List.of()), Template.UNAVAILABLE, List.of(plan)).text())
                .doesNotContain(confirm);
    }

    static Stream<Arguments> distinctPartialReadItems() {
        var exam = new SemanticQuery.Target("기말고사", false);
        var assignment = new SemanticQuery.Target("독해 과제", false);
        return java.util.stream.Stream.of(
                Arguments.of(new SemanticQuery.SubmissionStatistics(assignment, false), "제출률"),
                Arguments.of(new SemanticQuery.SubmissionStatistics(assignment, true), "미제출자"),
                Arguments.of(new SemanticQuery.ExamStatistics(exam, List.of(), null), "시험 통계"),
                Arguments.of(new SemanticQuery.ExamPassStatus(exam, 80), "합격 상태"),
                Arguments.of(new SemanticQuery.ExamRegistrationCheck(exam.name()), "응시자 등록 여부 확인"),
                Arguments.of(new SemanticQuery.ReportGenerationPreview(exam.name()), "성적표 생성 미리보기"),
                Arguments.of(new SemanticQuery.ReportDownload(new SemanticQuery.Target("RJ42", false)), "성적표 다운로드"),
                Arguments.of(new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 0, true), "반 수강생 수"),
                Arguments.of(new SemanticQuery.AnnouncementTargetNames("겨울 특강"), "공지 공개 대상"),
                Arguments.of(new SemanticQuery.AnnouncementReaderCount(new SemanticQuery.Target("겨울 특강", false)), "공지 열람 학생 수"),
                Arguments.of(new SemanticQuery.ClassEnrollmentPreview("가상 학생", "A반"), "수강 등록 확인"),
                Arguments.of(new SemanticQuery.StaffTerminationPreview("가상 직원"), "직원 퇴사 확인"),
                Arguments.of(new SemanticQuery.WithdrawalsThisMonth(), "이번 달 퇴원 이력"),
                Arguments.of(new SemanticQuery.QnaSummary(new SemanticQuery.Target("기말 일정", false)), "질문과 답변"),
                Arguments.of(new SemanticQuery.QnaUnanswered(24, true), "미답변 질문"),
                Arguments.of(new SemanticQuery.QnaCategory("보충"), "질문 분류"),
                Arguments.of(new SemanticQuery.RecentReviews(), "최근 리뷰"),
                Arguments.of(new SemanticQuery.ReviewAcademyScope(), "학원별 리뷰 기능 범위"),
                Arguments.of(new SemanticQuery.ReviewPopup(), "리뷰 팝업 설정"),
                Arguments.of(new SemanticQuery.ReviewAverageRating(), "리뷰 평점"),
                Arguments.of(new SemanticQuery.ReviewDeleteGuard(), "리뷰 삭제 범위"),
                Arguments.of(new SemanticQuery.AnnouncementDraft("휴강 안내", "휴강 일정을 알립니다."), "공지 초안"),
                Arguments.of(new SemanticQuery.AssignmentAtomicRead(SemanticQuery.AssignmentAtomicOperation.CURRENT_SUBMISSIONS,
                        "9", null, null), "과제 제출 정보"),
                Arguments.of(new SemanticQuery.CurrentAccountDetails(SemanticQuery.AccountProjection.ROLE), "내 계정 정보"),
                Arguments.of(new SemanticQuery.CurrentTenantIdentity(), "현재 학원"),
                Arguments.of(new SemanticQuery.WeeklyAnalysisRequirements(1), "성적 분석 예약 범위"),
                Arguments.of(new SemanticQuery.SummaryScopeRequirements(), "성적·제출률 조회 범위"),
                Arguments.of(new SemanticQuery.SchedulePolicy(), "예약 안내"),
                Arguments.of(new SemanticQuery.TenantDeletionGuard(), "학원 삭제 권한과 범위"),
                Arguments.of(new SemanticQuery.TenantRenameGuard(), "학원 이름 변경 권한"),
                Arguments.of(new SemanticQuery.StaffActivation("가상 강사"), "직원 활성 여부"),
                Arguments.of(new SemanticQuery.ActiveStaffCount(true), "활성 직원 수"),
                Arguments.of(new SemanticQuery.UnenrolledActiveStudents(true), "현재 미수강 활성 학생 명단"),
                Arguments.of(new SemanticQuery.InstructorClasses("가상 강사"), "담당 수업"),
                Arguments.of(new SemanticQuery.QuestionAuthorCheck("수업 공지"), "질문 작성자 기록"),
                Arguments.of(new SemanticQuery.ClassAnnouncementsLastWeek("A반"), "지난주 반 공지"),
                Arguments.of(new SemanticQuery.AnnouncementGroups("A반"), "전체 공지와 반 대상 공지"),
                Arguments.of(new SemanticQuery.ClassRemovalAnnouncementImpact("A반"), "반 삭제 시 공지 공개 범위"),
                Arguments.of(new SemanticQuery.StudentClasses("가상 학생"), "현재 수강 중인 수업"),
                Arguments.of(new SemanticQuery.RelativeClassGradeProjection(exam.name(), "A반", 5), "반별 상대등급 조회"),
                Arguments.of(new SemanticQuery.AssignmentRecipientEligibility(assignment.name(), "가상 학생", "A반"), "과제 대상 여부"),
                Arguments.of(new SemanticQuery.AssignmentRecipientHistory(assignment.name(), "가상 학생"), "과제 대상 이력"),
                Arguments.of(new SemanticQuery.AssignmentUnsubmitted(assignment.name()), "과제 미제출 학생"),
                Arguments.of(new SemanticQuery.AssignmentSubmissionRate(assignment.name()), "과제 제출률"),
                Arguments.of(new SemanticQuery.ExamPassRateCoverage(exam.name()), "시험 합격률과 미제출 범위"),
                Arguments.of(new SemanticQuery.PurposeExam(exam, SemanticQuery.ExamPurpose.EXAM_MANAGEMENT), "시험 용도 확인"),
                Arguments.of(new SemanticQuery.OmrIdentityLinkPolicy(), "OMR 학생 연결 정책"),
                Arguments.of(new SemanticQuery.OmrDuplicatePolicy(), "OMR 중복 업로드"));
    }

    @ParameterizedTest
    @MethodSource("distinctPartialReadItems")
    void partialSuccessNamesTheUnverifiedTaskWithoutOfferingItsApproval(SemanticQuery unresolved, String expectedLabel) {
        var count = new SemanticQuery.ActiveCount(true);
        var confirmed = new ResolvedPlan(UUID.randomUUID(), 0, count, List.of(), "active_students", owner.stamp());
        var missing = new ResolvedPlan(UUID.randomUUID(), 1, unresolved, List.of(), "other_population", owner.stamp());
        var result = new Result(count.metric(), count, confirmed.population(), List.of(), new Count(2), owner, asOf, true);
        var evidence = new Evidence(UUID.randomUUID().toString(), confirmed.id(), "count", 0, result);

        var response = renderer.render(document(List.of(evidence), List.of()), Template.UNAVAILABLE, List.of(confirmed, missing));
        assertThat(response.count()).isEqualTo(2);
        assertThat(response.text()).contains("조회하지 못한 항목: " + expectedLabel + ".")
                .doesNotContain(missing.id().toString(), "/성적표생성확인", "승인하려면");
    }

    static Stream<Arguments> targetClarifications() {
        var a = new SemanticQuery.Target("A반", false);
        return Stream.of(
                Arguments.of(new SemanticQuery.FindExam(null), Slot.EXAM, Resolution.MISSING, "시험의 이름"),
                Arguments.of(new SemanticQuery.FindAssignment(null), Slot.ASSIGNMENT, Resolution.MISSING, "과제의 이름"),
                Arguments.of(new SemanticQuery.ClassMembers(null, 0, true), Slot.CLASS, Resolution.MISSING, "수강생 수를 확인할 반 이름"),
                Arguments.of(new SemanticQuery.DistinctStudents(List.of()), Slot.CLASSES, Resolution.MISSING, "두 개 이상"),
                Arguments.of(new SemanticQuery.DistinctStudents(List.of(a)), Slot.CLASSES, Resolution.MISSING, "합산에 포함할 반"),
                Arguments.of(new SemanticQuery.AnnouncementAudience(null), Slot.ANNOUNCEMENT, Resolution.MISSING, "공개 범위를 확인할 공지"),
                Arguments.of(new SemanticQuery.AnnouncementReaderCount(null), Slot.ANNOUNCEMENT, Resolution.MISSING, "열람 인원을 확인할 공지"),
                Arguments.of(new SemanticQuery.QnaAnswerStatus(null), Slot.QNA, Resolution.MISSING, "답변 상태를 확인할 질문 제목"),
                Arguments.of(new SemanticQuery.QnaSummary(null), Slot.QNA, Resolution.MISSING, "요약할 질문 제목"),
                Arguments.of(new SemanticQuery.AnnouncementAudience(new SemanticQuery.Target("휴강 안내", false)),
                        Slot.ANNOUNCEMENT, Resolution.NOT_FOUND, "일치하는 공지를 찾지 못했습니다"),
                Arguments.of(new SemanticQuery.OmrJobStatus(new SemanticQuery.Target("J71", false)),
                        Slot.GRADING_JOB, Resolution.NOT_FOUND, "OMR 채점 작업"),
                Arguments.of(new SemanticQuery.ReportDownload(new SemanticQuery.Target("RJ81", false)),
                        Slot.REPORT_JOB, Resolution.NOT_FOUND, "성적표 생성 작업"));
    }

    @ParameterizedTest
    @MethodSource("targetClarifications")
    void targetClarificationAsksForTheActualMissingOrUnknownResource(
            SemanticQuery query, Slot slot, Resolution resolution, String expected) {
        var notice = new Notice(0, resolution, new PendingSlot(0, slot, 0), List.of(), owner, query);
        var result = renderer.render(document(List.of(), List.of(notice)), Template.CLARIFICATION, List.of());
        assertThat(result.text()).contains(expected);
        assertThat(result.templateCode()).isEqualTo("clarification");
        assertThat(result.count()).isNull();
        assertThat(result.items()).isNull();
        assertThat(result.choices()).isNull();
    }

    @Test
    void visualizesOnlyVerifiedFactsAndKeepsTheTextFallback() {
        var exam = new SemanticQuery.ExamStatistics(new SemanticQuery.Target("모의고사", false), List.of(), null);
        var students = new SemanticQuery.ActiveList(true, 0);
        var examFact = new Result(exam.metric(), exam, "exam", List.of(),
                new ExamStats(3, 83.0, List.of(new ScoreBand("80–89", 2, 66.7), new ScoreBand("90–100", 1, 33.3))),
                owner, asOf, true);
        var roster = new Result(students.metric(), students, "roster", List.of(),
                new Students(List.of(new StudentRow(123L, "테스트 학생", true)), 1, 0, 0, 50, false, false),
                owner, asOf, true);
        var answer = renderer.render(document(List.of(
                new Evidence("exam", UUID.randomUUID(), "exam", 0, examFact),
                new Evidence("roster", UUID.randomUUID(), "roster", 1, roster)), List.of()),
                Template.EVIDENCE, List.of());
        var visuals = SemanticStorageJson.encode(answer).path("visuals");

        assertThat(answer.text()).contains("확인된 조회 결과", "조회 기준");
        assertThat(visuals.size()).isEqualTo(5);
        assertThat(visuals.path(0).path("type").asText()).isEqualTo("metrics");
        assertThat(visuals.path(1).path("points").path(0).path("value").asInt()).isEqualTo(2);
        assertThat(visuals.path(2).path("rows").path(1).path(2).asText()).isEqualTo("33.3%");
        assertThat(visuals.path(3).path("metrics").path(0).path("value").asText()).isEqualTo("1명");
        assertThat(visuals.path(4).path("rows").path(0).path(0).asText()).isEqualTo("테스트 학생");
        assertThat(visuals.toString()).doesNotContain("123");
    }

    @Test
    void leavesClarificationsAndUnavailableEvidenceWithoutVisuals() {
        var clarification = renderer.conditionClarification(SemanticPendingField.SCORE);
        assertThat(SemanticStorageJson.encode(clarification).has("visuals")).isFalse();
    }

    private static Document document(List<Evidence> facts, List<Notice> notices) {
        return new Document(2, 1, "0".repeat(64), UUID.randomUUID(), 0, "fixture-prepared",
                facts.stream().map(Evidence::planId).toList(), facts, null, null, notices);
    }
}
