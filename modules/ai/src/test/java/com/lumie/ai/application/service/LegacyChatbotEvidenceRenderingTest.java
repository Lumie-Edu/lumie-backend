package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.service.ChatbotTurnService.EvidenceResponse;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.classroom.api.ClassService;
import com.lumie.exam.api.ExamService;
import com.lumie.staff.api.StaffService;
import com.lumie.student.api.StudentService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class LegacyChatbotEvidenceRenderingTest {
    private static final String ROSTER = "assignment recipient roster";
    private static final Instant AT = Instant.parse("2026-12-02T03:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final LegacyChatbotSupport legacy = new LegacyChatbotSupport(mapper, mock(StudentService.class),
            mock(StaffService.class), mock(ClassService.class), mock(ExamService.class), mock(AssignmentService.class));

    @Test
    void anAggregateAssignmentAnswerDoesNotExposeUnsubmittedNamesWithoutTheRosterRequest() {
        var evidence = new EvidenceResponse("assignment", "success", "complete", ROSTER, AT, Map.of(
                "recipientCount", 2, "submittedCount", 1, "instructorScope", true, "scopeComplete", true,
                "unsubmitted", List.of(Map.of("id", 21L, "studentName", "가상 학생"))));
        var aggregate = render("과제 제출률은?", evidence);
        assertThat(aggregate.path("text").asText()).contains("현재 담당 학생", "1/2명", "50.0%")
                .doesNotContain("가상 학생");
        assertThat(aggregate.has("unsubmitted")).isFalse();

        var roster = render("과제 미제출 학생은?", evidence);
        assertThat(roster.path("text").asText()).contains("미제출 가상 학생", "2026-12-02 12:00:00 KST");
        assertThat(roster.path("unsubmitted").size()).isOne();
    }

    @Test
    void emptyCohortsDoNotProduceFabricatedRatesOrAverages() {
        var assignment = render("과제 제출 현황", new EvidenceResponse("assign", "empty", "partial",
                ROSTER, AT, Map.of("instructorScope", true)));
        assertThat(assignment.path("text").asText()).contains("담당 학생 범위", "0/0명", "제출률을 계산할 수 없습니다");
        var exam = render("A반 시험 80점 미만 평균", new EvidenceResponse("exam", "empty", "complete",
                "official exam results below 80", AT, Map.of("resultCount", 0, "classNames", "A반")));
        assertThat(exam.path("text").asText()).contains("A반", "80점 미만", "응시 0명", "평균을 계산할 수 없습니다");
        var classroom = render("A반 수강생", new EvidenceResponse("class", "empty", "complete",
                "current members of A반", AT, Map.of("classId", 11L)));
        assertThat(classroom.path("count").asInt()).isZero();
        assertThat(classroom.path("items").isArray()).isTrue();
        assertThat(classroom.path("items").isEmpty()).isTrue();
    }

    @Test
    void scoreHistoryKeepsMissingGradesAndDoesNotIncludeStudentIdsInTheAnswer() {
        var scores = new EvidenceResponse("scores", "success", "complete", "selected student exam results", AT,
                Map.of("scores", List.of(Map.of("studentId", 521L, "score", 80, "grade", 2),
                        Map.of("studentId", 521L, "score", 60))));
        var response = render("학생 시험 성적", scores);
        assertThat(response.path("text").asText()).contains("80점 · 2등급", "60점", "KST")
                .doesNotContain("null", "521");
        assertThat(response.has("scores")).isFalse();
    }

    @Test
    void completeAndBoundedStudentListsAnnounceWhetherMoreDataCanBeRead() {
        var rows = List.of(Map.of("studentName", "가상 학생"));
        var page = render("재원생", new EvidenceResponse("page", "success", "partial",
                "active students page 1", AT, Map.of("students", rows, "hasMore", true)));
        assertThat(page.path("text").asText()).contains("다음 페이지");
        assertThat(page.path("hasMore").asBoolean()).isTrue();
        var capped = render("재원생", new EvidenceResponse("page", "success", "partial",
                "active students page 3", AT, Map.of("students", rows, "hasMore", false, "truncated", true)));
        assertThat(capped.path("text").asText()).contains("안전 조회 한도").doesNotContain("다음 페이지");
        assertThat(capped.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void partialResponsesPreserveVerifiedFactsAndReportEachMissingDomainIndependently() {
        var turn = turn("활성 학생 수와 시험 결과, 과제 현황, 반 명단");
        var count = new EvidenceResponse("students", "success", "partial", "active students", AT,
                Map.of("count", 2, "hasMore", true));
        turn.replaceEvidence(mapper.valueToTree(List.of(count)));
        var response = legacy.renderStoredEvidence(turn, "unavailable",
                "failed:exam_statistics,resolve_exam,assignment_submission_statistics,class_members");
        assertThat(response.path("templateCode").asText()).isEqualTo("unavailable");
        assertThat(response.path("text").asText()).contains("활성 학생 2명", "확인된 범위", "시험 결과 조회에 실패",
                "과제 제출 현황 조회에 실패", "수강 현황 조회에 실패");
        assertThat(response.path("evidenceIds").size()).isOne();
    }

    @Test
    void aCombinedAnswerKeepsOfficialAverageAndAssignmentDenominatorSeparate() {
        var exam = new EvidenceResponse("exam", "success", "complete", "official exam results", AT, Map.of(
                "resultCount", 2, "averageScore", 75.0, "scoreDistribution", Map.of(70, 1, 80, 1)));
        var assignment = new EvidenceResponse("assignment", "success", "complete", ROSTER, AT,
                Map.of("recipientCount", 4, "submittedCount", 1));
        var turn = turn("시험 평균과 과제 제출률");
        turn.replaceEvidence(mapper.valueToTree(List.of(exam, assignment)));
        var rendered = legacy.renderStoredEvidence(turn, "facts", null);
        assertThat(rendered.path("text").asText()).contains("응시 2명", "평균 75.00점", "제출 1/4명", "25.0%");
        assertThat(rendered.path("evidenceIds").get(0).asText()).isEqualTo("exam");
        assertThat(rendered.path("evidenceIds").get(1).asText()).isEqualTo("assignment");
    }

    @Test
    void aBoundedRosterDoesNotTurnAnUnresolvedSecondReadIntoAnEmptyResult() {
        var partial = new EvidenceResponse("roster", "success", "partial", "active students page 3", AT,
                Map.of("students", List.of(Map.of("studentName", "가상 학생"))));
        var denied = new EvidenceResponse("exam", "denied", "not_applicable", "시험 성적", AT, Map.of());
        var turn = turn("학생 명단과 시험 성적");
        turn.replaceEvidence(mapper.valueToTree(List.of(partial, denied)));
        var response = legacy.renderStoredEvidence(turn, "facts", null);
        assertThat(response.path("text").asText()).contains("가상 학생", "목록 일부", "시험 성적 항목은 권한 범위 밖");
        assertThat(response.path("text").asText()).doesNotContain("시험 성적 결과가 없습니다");
    }

    @Test
    void missingDataAndClarificationDoNotReportVerifiedFacts() {
        var turn = turn("가상 과제를 알려 주세요");
        assertThat(legacy.renderStoredEvidence(turn, "facts", null).path("templateCode").asText()).isEqualTo("unavailable");
        assertThat(legacy.renderStoredEvidence(turn, "clarification", " ").path("text").asText()).contains("대상이나 기간");
        assertThat(legacy.renderStoredEvidence(turn, "clarification", "  과제명을 알려 주세요.  ").path("text").asText())
                .isEqualTo("과제명을 알려 주세요.");
        var unavailable = render("가상 과제", new EvidenceResponse("assignment", "not_found", "complete", ROSTER, AT, Map.of()));
        assertThat(unavailable.path("text").asText()).contains("일치하는 대상을 찾지 못했습니다");
        assertThat(unavailable.has("unsubmitted")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"empty", "not_found", "retryable_failure"})
    void independentMissingOutcomesMustNotAlterTheOtherVerifiedCount(String outcome) {
        var student = new EvidenceResponse("enrollment", "success", "complete", "재원생", AT, Map.of("count", 3));
        var exam = new EvidenceResponse("exam", outcome, "complete", "시험", AT, Map.of());
        var subject = turn("재원생 수와 시험 현황");
        subject.replaceEvidence(mapper.valueToTree(List.of(student, exam)));
        var body = legacy.renderStoredEvidence(subject, "facts", null);
        assertThat(body.path("text").asText()).contains("활성 학생 3명", switch (outcome) {
            case "empty" -> "시험 결과가 없습니다";
            case "not_found" -> "시험에서 일치하는 대상을 찾지 못했습니다";
            case "retryable_failure" -> "시험 조회가 일부 또는 일시 실패했습니다";
            default -> throw new IllegalArgumentException("Unknown lookup outcome");
        });
        assertThat(body.path("evidenceIds").size()).isEqualTo(2);
    }

    @Test
    void filteredExamSummaryDisplaysCountThresholdAndOrderedDistribution() {
        var evidence = new EvidenceResponse("exam", "success", "complete", "official exam results below 90", AT,
                Map.of("resultCount", 3L, "averageScore", 76.0, "classNames", "A반",
                        "scoreDistribution", Map.of(80, 2, 68, 1)));
        assertThat(render("A반 성적", evidence).path("text").asText())
                .contains("A반", "90점 미만", "응시 3명", "평균 76.00점", "68점 1명, 80점 2명");
    }

    @Test
    void aSingleActiveCountDistinguishesConfirmedAndBoundedPopulations() {
        var complete = new EvidenceResponse("enrollment", "success", "complete", "재원생", AT, Map.of("count", 3));
        var partial = new EvidenceResponse("enrollment", "success", "partial", "재원생", AT, Map.of("count", 3, "hasMore", true));
        assertThat(render("재원생 수", complete).path("text").asText()).startsWith("활성 학생은 3명입니다.");
        assertThat(render("재원생 수", partial).path("text").asText()).startsWith("확인된 범위에서 활성 학생은 3명입니다.");
    }

    private JsonNode render(String message, EvidenceResponse evidence) {
        var turn = turn(message);
        turn.replaceEvidence(mapper.valueToTree(evidence));
        return legacy.renderStoredEvidence(turn, "facts", null);
    }

    private static ChatbotTurn turn(String message) {
        var conversation = new ChatbotConversation(41L, "fixture", AT.plusSeconds(3600));
        return new ChatbotTurn(conversation, 41L, "request", "hash", message, null, AT);
    }
}
