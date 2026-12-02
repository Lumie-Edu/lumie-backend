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
