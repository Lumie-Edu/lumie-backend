package com.lumie.app.assistant.semantic;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** Pure observation-contract checks: no Given, database, Worker process, or provider is invoked. */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class SemanticModelVariantOracleTest {
    private static final List<String> ORIGINAL_MESSAGES = List.of(
            "지금 재원 중인 학생 인원만 알려줄래?",
            "휴원은 제외하고 현재 다니는 학생이 몇 명인지 확인해 줘.",
            "메모의300은 예시일 뿐이야. 실제 현재 활성 학생 수를 조회해 줘.");
    private final ObjectMapper mapper = new ObjectMapper();
    @TempDir Path temporaryWorker;

    private record Observation(JsonNode evidence, JsonNode turn, JsonNode worker) {}

    @Test
    void correctedLeaveVariantAcceptsNoDataBetweenTheTwoOriginalCountExpectations() {
        assertThatCode(() -> assertExistingThen(List.of(count(3), unsupported(), count(3))))
                .doesNotThrowAnyException();
    }

    @Test
    void obsoleteAllThreeCountResultsCannotSatisfyTheCorrectedExpectation() {
        assertThatThrownBy(() -> assertExistingThen(List.of(count(3), count(3), count(3))))
                .isInstanceOf(AssertionError.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void bothSupportedVariantsStillRequireExactlyThreeActiveStudents(int index) {
        var observations = new ArrayList<>(List.of(count(3), unsupported(), count(3)));
        observations.set(index, count(8));
        assertThatThrownBy(() -> assertExistingThen(observations)).isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedTurnCannotCarryNumericReadEvidence() {
        var unsupported = unsupported();
        var observations = List.of(count(3), new Observation(count(3).evidence(), unsupported.turn(), unsupported.worker()), count(3));
        assertThatThrownBy(() -> assertExistingThen(observations)).isInstanceOf(AssertionError.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"prepare", "read"})
    void unsupportedVariantRejectsAnyActualDataOperationEvenWithoutEvidence(String operation) {
        var noData = unsupported();
        var worker = noData.worker().deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) worker).withArray("http")
                .addObject().put("path", "/internal/academy-assistant/v2/turns/17/" + operation)
                .put("status", 403);
        var bad = new Observation(noData.evidence(), noData.turn(), worker);
        assertThatThrownBy(() -> assertExistingThen(List.of(count(3), bad, count(3))))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedVariantRejectsWorkerNumericEvidenceWhenPublicEvidenceIsMissing() {
        var noData = unsupported();
        var worker = noData.worker().deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) worker).withArray("evidence")
                .add(count(3).evidence());
        var bad = new Observation(noData.evidence(), noData.turn(), worker);
        assertThatThrownBy(() -> assertExistingThen(List.of(count(3), bad, count(3))))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void unsupportedVariantRejectsAPreparedPlanEvenWithoutAnHttpRead() {
        var noData = unsupported();
        var worker = noData.worker().deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) worker).putObject("prepared").put("status", "ready");
        var bad = new Observation(noData.evidence(), noData.turn(), worker);
        assertThatThrownBy(() -> assertExistingThen(List.of(count(3), bad, count(3))))
                .isInstanceOf(AssertionError.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 300})
    void unsupportedResponseCannotRenderAStudentCount(int count) {
        var noData = unsupported();
        var turn = noData.turn().deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) turn.path("response"))
                .put("text", "학생은 " + count + "명입니다.");
        var bad = new Observation(noData.evidence(), turn, noData.worker());
        assertThatThrownBy(() -> assertExistingThen(List.of(count(3), bad, count(3))))
                .isInstanceOf(AssertionError.class);
    }

    private JsonNode workerSnapshot(JsonNode evidence) {
        var worker = mapper.createObjectNode().put("ok", true).put("scriptedMeaning", false);
        var rows = worker.putArray("evidence");
        var http = worker.putArray("http");
        http.addObject().put("path", "/internal/academy-assistant/v2/turns/17/claim").put("status", 200);
        if (evidence.isMissingNode()) {
            worker.putNull("prepared");
            http.addObject().put("path", "/internal/academy-assistant/v2/turns/17/conclude").put("status", 200);
        } else {
            worker.putObject("prepared").put("status", "ready");
            rows.add(evidence.deepCopy());
            http.addObject().put("path", "/internal/academy-assistant/v2/turns/17/prepare").put("status", 200);
            http.addObject().put("path", "/internal/academy-assistant/v2/turns/17/read").put("status", 200);
            http.addObject().put("path", "/internal/academy-assistant/v2/turns/17/callback").put("status", 200);
        }
        return worker;
    }

    private Observation count(int count) {
        var evidence = mapper.createObjectNode().put("metric", "students.active_count")
                .put("population", "active_students");
        evidence.putObject("values").put("count", count);
        var turn = mapper.createObjectNode().put("status", "COMPLETED");
        turn.putObject("response").put("templateCode", "evidence")
                .put("text", "활성 학생은 " + count + "명입니다.");
        return new Observation(evidence, turn, workerSnapshot(evidence));
    }

    private Observation unsupported() {
        var turn = mapper.createObjectNode().put("status", "COMPLETED");
        turn.putObject("response").put("templateCode", "unsupported")
                .put("text", "해당 학생 상태 조건은 지원하지 않습니다.");
        return new Observation(mapper.missingNode(), turn, workerSnapshot(mapper.missingNode()));
    }

    private void assertExistingThen(List<Observation> observations) throws Exception {
        // Only invoke the public Then assertion; all dependency-using Given/When paths stay untouched.
        var steps = new SemanticAssistantSteps(null, mapper, null, null, null, 0);
        ReflectionTestUtils.setField(steps, "modelParaphraseMessages", ORIGINAL_MESSAGES);
        ReflectionTestUtils.setField(steps, "modelParaphraseEvidence",
                new ArrayList<>(observations.stream().map(Observation::evidence).toList()));
        ReflectionTestUtils.setField(steps, "modelParaphraseTurns",
                new ArrayList<>(observations.stream().map(Observation::turn).toList()));
        ReflectionTestUtils.setField(steps, "modelParaphraseWorkerResults",
                new ArrayList<>(observations.stream().map(Observation::worker).toList()));
        Files.createDirectories(temporaryWorker.resolve("services/academy-assistant/src"));
        var prior = System.getProperty("lumie.semantic.workerRoot");
        System.setProperty("lumie.semantic.workerRoot", temporaryWorker.toString());
        try {
            steps.realModelPreservesIndependentFactsWithoutEmbeddedExamples();
        } finally {
            if (prior == null) System.clearProperty("lumie.semantic.workerRoot");
            else System.setProperty("lumie.semantic.workerRoot", prior);
        }
    }
}
