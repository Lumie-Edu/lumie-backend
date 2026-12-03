package com.lumie.ai.application.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.service.ChatbotTurnService.EvidenceResponse;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Renders already recorded evidence for the legacy chatbot protocol. */
@Component
@RequiredArgsConstructor
class LegacyChatbotEvidenceRenderer {
    private final ObjectMapper objectMapper;

    static String asOfSuffix(Instant asOf) {
        return "\n조회 기준: " + java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'KST'")
                .withZone(java.time.ZoneId.of("Asia/Seoul")).format(asOf);
    }

    static String textWithStoredAsOf(String text, Map<?, ?> response) {
        return response.get("asOf") instanceof String asOf ? text + asOfSuffix(Instant.parse(asOf)) : text;
    }

    JsonNode renderStoredEvidence(ChatbotTurn turn, String templateCode, String message) {
        JsonNode rendered = renderEvidenceBody(turn, templateCode, message);
        if (rendered instanceof com.fasterxml.jackson.databind.node.ObjectNode object
                && rendered.path("asOf").isTextual() && rendered.path("text").isTextual()) {
            object.put("text", rendered.path("text").asText() + asOfSuffix(Instant.parse(rendered.path("asOf").asText())));
        }
        return rendered;
    }

    private JsonNode renderEvidenceBody(ChatbotTurn turn, String templateCode, String message) {
        if ("clarification".equals(templateCode)) {
            String clarification = message == null || message.isBlank()
                    ? "대상이나 기간을 더 알려 주세요." : message.strip();
            return serialize(Map.of("templateCode", templateCode, "text", clarification));
        }
        if ("unsupported".equals(templateCode)) {
            return serialize(Map.of("templateCode", templateCode, "text", "이 요청은 현재 지원하지 않습니다."));
        }
        List<EvidenceResponse> evidences = readEvidence(turn.getEvidenceJson());
        if ("unavailable".equals(templateCode) && !evidences.isEmpty()
                && message != null && message.startsWith("failed:")) {
            List<String> failed = java.util.Arrays.stream(message.substring("failed:".length()).split(","))
                    .map(operation -> switch (operation) {
                        case "active_student_count", "active_student_list" -> "학생 현황";
                        case "exam_statistics", "student_exam_scores", "resolve_exam" -> "시험 결과";
                        case "assignment_submission_statistics", "resolve_assignment" -> "과제 제출 현황";
                        case "class_members", "distinct_class_member_count" -> "수강 현황";
                        default -> "요청 항목";
                    }).distinct().map(label -> label + " 조회에 실패했습니다. 값을 확인하지 못했습니다.").toList();
            String text = evidences.stream().map(this::summarizeEvidence)
                    .collect(java.util.stream.Collectors.joining("\n")) + "\n" + String.join("\n", failed);
            return serialize(Map.of("templateCode", "unavailable", "text", text,
                    "evidenceIds", evidences.stream().map(EvidenceResponse::evidenceId).toList()));
        }
        if (evidences.size() > 1) {
            List<String> sections = evidences.stream().map(this::summarizeEvidence).toList();
            return serialize(Map.of("templateCode", "facts", "text", String.join("\n", sections),
                    "evidenceIds", evidences.stream().map(EvidenceResponse::evidenceId).toList()));
        }
        if (turn.getEvidenceJson() == null) {
            return serialize(Map.of("templateCode", "unavailable", "text", "조회 결과를 확인할 수 없습니다."));
        }
        try {
            EvidenceResponse evidence = objectMapper.treeToValue(turn.getEvidenceJson(), EvidenceResponse.class);
            if ("ambiguous".equals(evidence.outcome())) {
                Object rawCandidates = evidence.data().get("candidates");
                List<?> candidates = rawCandidates instanceof List<?> list ? list : List.of();
                List<String> labels = candidateDisplayLabels(candidates);
                String text = labels.isEmpty() ? "여러 후보가 있습니다. 대상을 더 구체적으로 알려 주세요."
                        : "여러 후보가 있습니다. " + String.join(", ", labels) + " 중에서 골라 주세요.";
                return serialize(Map.of("templateCode", "clarification", "text", text,
                        "choices", candidates, "scope", evidence.scope()));
            }
            if ("not_found".equals(evidence.outcome())) {
                return serialize(Map.of("templateCode", "facts", "text", "일치하는 대상을 찾지 못했습니다.",
                        "scope", evidence.scope()));
            }
            if ("empty".equals(evidence.outcome())) {
                if (evidence.scope().startsWith("official exam results")) {
                    String classLabel = String.valueOf(evidence.data().getOrDefault("classNames", ""));
                    String condition = evidence.scope().startsWith("official exam results below ")
                            ? evidence.scope().substring("official exam results below ".length()) + "점 미만 · " : "";
                    return serialize(Map.of("templateCode", "facts", "text",
                            (classLabel.isBlank() ? "" : classLabel + " · ") + condition
                                    + "응시 " + evidence.data().getOrDefault("resultCount", 0) + "명 · 평균을 계산할 수 없습니다.",
                            "scope", evidence.scope(), "asOf", evidence.asOf().toString(),
                            "evidenceId", evidence.evidenceId()));
                }
                if ("assignment recipient roster".equals(evidence.scope())) {
                    return serialize(Map.of("templateCode", "facts", "text",
                            (Boolean.TRUE.equals(evidence.data().get("instructorScope")) ? "확인 가능한 담당 학생 범위 · " : "")
                                    + "제출 0/0명 · 대상 0명 · 제출률을 계산할 수 없습니다.", "scope", evidence.scope(),
                            "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
                }
                if (evidence.scope().startsWith("current members of ")) {
                    return serialize(Map.of("templateCode", "facts", "text", "현재 수강생은 0명입니다.",
                            "scope", evidence.scope(), "items", List.of(), "count", 0,
                            "hasMore", false, "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
                }
                return serialize(Map.of("templateCode", "facts", "text", "대상은 확인했지만 결과가 없습니다.",
                        "scope", evidence.scope()));
            }
            if ("assignment recipient roster".equals(evidence.scope())) {
                Object unsubmittedData = evidence.data().get("unsubmitted");
                List<?> unsubmitted = unsubmittedData instanceof List<?> list ? list : List.of();
                List<String> names = unsubmitted.stream().filter(Map.class::isInstance).map(Map.class::cast)
                        .map(student -> student.get("studentName"))
                        .filter(String.class::isInstance).map(String.class::cast).toList();
                String visibleScope = Boolean.TRUE.equals(evidence.data().get("instructorScope"))
                        ? (Boolean.FALSE.equals(evidence.data().get("scopeComplete")) ? "확인된 일부 담당 학생 중 과제 대상 기준 · " : "현재 담당 학생 중 과제 대상 기준 · ") : "";
                Object recipients = evidence.data().get("recipientCount");
                Object submitted = evidence.data().get("submittedCount");
                double rate = recipients instanceof Number recipientCount && recipientCount.longValue() > 0
                        && submitted instanceof Number submittedCount
                        ? submittedCount.doubleValue() * 100d / recipientCount.doubleValue() : 0d;
                if (!turn.getRequestText().contains("미제출")) {
                    return serialize(Map.of("templateCode", "facts", "scope", evidence.scope(),
                            "text", visibleScope + "제출 " + submitted + "/" + recipients + "명 · "
                                    + String.format(java.util.Locale.ROOT, "%.1f", rate) + "%",
                            "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
                }
                return serialize(Map.of("templateCode", "facts", "scope", evidence.scope(),
                        "text", visibleScope + "제출 " + submitted + "/" + recipients + "명 · "
                                + String.format(java.util.Locale.ROOT, "%.1f", rate)
                                + "% · 미제출 " + String.join(", ", names),
                        "unsubmitted", unsubmitted, "asOf", evidence.asOf().toString(),
                        "evidenceId", evidence.evidenceId()));
            }
            if (!"success".equals(evidence.outcome())) {
                return serialize(Map.of("templateCode", "limited", "text", "요청한 데이터에 접근할 수 없습니다."));
            }
            Object count = evidence.data().get("count");
            if (count instanceof Number) {
                boolean partial = Boolean.TRUE.equals(evidence.data().get("hasMore"));
                String text = partial ? "확인된 범위에서 활성 학생은 " + count + "명입니다."
                        : "활성 학생은 " + count + "명입니다.";
                return serialize(Map.of("templateCode", "facts", "text", text,
                        "scope", evidence.scope(), "count", count, "hasMore", partial, "asOf", evidence.asOf().toString(),
                        "evidenceId", evidence.evidenceId()));
            }
            Object studentsData = evidence.data().get("students");
            if (studentsData instanceof List<?> rows) {
                List<String> names = rows.stream()
                        .filter(Map.class::isInstance)
                        .map(Map.class::cast)
                        .map(row -> row.get("studentName"))
                        .filter(String.class::isInstance)
                        .map(String.class::cast)
                        .toList();
                boolean hasMore = Boolean.TRUE.equals(evidence.data().get("hasMore"));
                boolean truncated = Boolean.TRUE.equals(evidence.data().get("truncated"));
                String suffix = hasMore ? " · 다음 페이지가 있습니다."
                        : truncated ? " · 안전 조회 한도에 도달해 목록 일부만 표시했습니다." : "";
                String text = String.join(", ", names) + suffix;
                return serialize(Map.of("templateCode", "facts", "text", text,
                        "scope", evidence.scope(), "items", rows,
                        "hasMore", hasMore,
                        "truncated", truncated,
                        "asOf", evidence.asOf().toString(),
                        "evidenceId", evidence.evidenceId()));
            }
            Object average = evidence.data().get("averageScore");
            if (average instanceof Number number) {
                Object resultCount = evidence.data().get("resultCount");
                Object distribution = evidence.data().getOrDefault("scoreDistribution", Map.of());
                String condition = evidence.scope().startsWith("official exam results below ")
                        ? evidence.scope().substring("official exam results below ".length()) + "점 미만 · " : "";
                String classLabel = String.valueOf(evidence.data().getOrDefault("classNames", ""));
                String summary = (classLabel.isBlank() ? "" : classLabel + " · ") + condition + "응시 " + resultCount + "명 · 평균 "
                        + String.format(java.util.Locale.ROOT, "%.2f", number.doubleValue()) + "점";
                if (distribution instanceof Map<?, ?> scores && !scores.isEmpty()) {
                    summary += "\n점수별 인원: " + scores.entrySet().stream()
                            .sorted(java.util.Comparator.comparingDouble(entry -> Double.parseDouble(entry.getKey().toString())))
                            .map(entry -> entry.getKey() + "점 " + entry.getValue() + "명")
                            .collect(java.util.stream.Collectors.joining(", "));
                }
                return serialize(Map.of("templateCode", "facts",
                        "text", summary,
                        "distribution", distribution,
                        "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
            }
            Object unsubmittedData = evidence.data().get("unsubmitted");
            if (unsubmittedData instanceof List<?> unsubmitted) {
                List<String> names = unsubmitted.stream().filter(Map.class::isInstance).map(Map.class::cast)
                        .map(student -> student.get("studentName"))
                        .filter(String.class::isInstance).map(String.class::cast).toList();
                Object recipients = evidence.data().get("recipientCount");
                Object submitted = evidence.data().get("submittedCount");
                double rate = recipients instanceof Number recipientCount && recipientCount.longValue() > 0
                        && submitted instanceof Number submittedCount
                        ? submittedCount.doubleValue() * 100d / recipientCount.doubleValue() : 0d;
                return serialize(Map.of("templateCode", "facts", "text",
                        "제출 " + submitted + "/" + recipients + "명 · " + String.format(java.util.Locale.ROOT, "%.1f", rate)
                                + "% · 미제출 " + String.join(", ", names),
                        "unsubmitted", unsubmitted, "asOf", evidence.asOf().toString(),
                        "evidenceId", evidence.evidenceId()));
            }
            Object scoreData = evidence.data().get("scores");
            if (scoreData instanceof List<?> scores) {
                List<String> lines = scores.stream().filter(Map.class::isInstance).map(Map.class::cast)
                        .map(score -> score.get("score") + "점" + (score.get("grade") == null ? "" : " · " + score.get("grade") + "등급"))
                        .toList();
                return serialize(Map.of("templateCode", "facts", "text", String.join(", ", lines),
                        "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
            }
            Object candidates = evidence.data().get("candidates");
            if (candidates instanceof List<?> rows) {
                List<String> labels = candidateDisplayLabels(rows);
                String text = labels.isEmpty() ? "요청한 대상을 찾았습니다." : String.join(", ", labels);
                return serialize(Map.of("templateCode", "facts", "text", text, "choices", rows,
                        "scope", evidence.scope(), "asOf", evidence.asOf().toString()));
            }
            return serialize(Map.of("templateCode", "facts", "text", "조회 결과를 확인했습니다.",
                    "asOf", evidence.asOf().toString(), "evidenceId", evidence.evidenceId()));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored assistant evidence is invalid", exception);
        }
    }

    private List<String> candidateDisplayLabels(List<?> candidates) {
        List<String> labels = new java.util.ArrayList<>();
        for (int index = 0; index < candidates.size(); index++) {
            if (!(candidates.get(index) instanceof Map<?, ?> candidate)) continue;
            Object classes = candidate.get("classNames");
            String discriminator = candidate.get("className") instanceof String name ? name
                    : classes instanceof List<?> names ? names.stream().map(String::valueOf)
                            .collect(java.util.stream.Collectors.joining(", ")) : "";
            labels.add((index + 1) + "번 " + candidate.get("name")
                    + (discriminator.isBlank() ? "" : " (" + discriminator + ")"));
        }
        return labels;
    }

    List<EvidenceResponse> readEvidence(JsonNode json) {
        if (json == null || json.isNull() || json.isMissingNode()) {
            return new java.util.ArrayList<>();
        }
        if (json.isArray()) {
            List<EvidenceResponse> evidence = new java.util.ArrayList<>();
            json.forEach(item -> evidence.add(objectMapper.convertValue(item, EvidenceResponse.class)));
            return evidence;
        }
        return new java.util.ArrayList<>(List.of(objectMapper.convertValue(json, EvidenceResponse.class)));
    }

    private String summarizeEvidence(EvidenceResponse evidence) {
        String text = summarizeEvidenceBody(evidence);
        return List.of("success", "empty").contains(evidence.outcome()) ? text + asOfSuffix(evidence.asOf()) : text;
    }

    private String summarizeEvidenceBody(EvidenceResponse evidence) {
        if ("denied".equals(evidence.outcome())) {
            return "요청한 " + evidence.scope() + " 항목은 권한 범위 밖입니다.";
        }
        if ("retryable_failure".equals(evidence.outcome())) {
            return evidence.scope() + " 조회가 일부 또는 일시 실패했습니다.";
        }
        if ("not_found".equals(evidence.outcome())) {
            return evidence.scope() + "에서 일치하는 대상을 찾지 못했습니다.";
        }
        if ("empty".equals(evidence.outcome())) {
            return evidence.scope() + " 결과가 없습니다.";
        }
        Object count = evidence.data().get("count");
        if (count instanceof Number) {
            return "활성 학생 " + count + "명"
                    + ("partial".equals(evidence.completeness()) ? " · 확인된 범위의 인원이며 전체가 아닙니다." : "");
        }
        Object average = evidence.data().get("averageScore");
        if (average instanceof Number number) {
            return "시험 결과 응시 " + evidence.data().get("resultCount")
                    + "명 · 평균 " + String.format(java.util.Locale.ROOT, "%.2f", number.doubleValue()) + "점 · 분포 "
                    + evidence.data().getOrDefault("scoreDistribution", Map.of());
        }
        if (evidence.data().get("students") instanceof List<?> rows) {
            String names = rows.stream().filter(Map.class::isInstance).map(Map.class::cast)
                    .map(row -> String.valueOf(row.get("studentName")))
                    .collect(java.util.stream.Collectors.joining(", "));
            return "학생 목록: " + names + ("partial".equals(evidence.completeness())
                    ? " · 목록 일부입니다. 다음 페이지 또는 조회 범위를 확인해 주세요." : "");
        }
        Object recipients = evidence.data().get("recipientCount");
        if (recipients instanceof Number) {
            Object submitted = evidence.data().get("submittedCount");
            double rate = ((Number) submitted).doubleValue() * 100d / ((Number) recipients).doubleValue();
            return evidence.scope() + " 제출 " + submitted + "/" + recipients + "명 · "
                    + String.format(java.util.Locale.ROOT, "%.1f", rate) + "%";
        }
        return evidence.scope() + " 조회가 완료됐습니다.";
    }

    private JsonNode serialize(Map<String, Object> event) {
        return objectMapper.valueToTree(event);
    }

}
