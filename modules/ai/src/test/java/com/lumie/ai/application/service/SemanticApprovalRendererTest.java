package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand.Action;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Template;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class SemanticApprovalRendererTest {

    @ParameterizedTest
    @EnumSource(Action.class)
    void displaysTheExpectedApprovalIdOnlyForAnAvailablePreview(Action action) {
        var previewId = UUID.randomUUID();
        var planId = UUID.randomUUID();
        var taskId = UUID.randomUUID();
        var scope = new AccessScope(7, 41, "OWNER", List.of(), List.of(), true);
        var handler = new SemanticAnswerRenderer(result -> "미리보기");
        String approval = action.message(switch (action) {
            case SCHEDULE -> taskId;
            case GENERATE_REPORT -> planId;
            default -> previewId;
        });
        var query = queryFor(action);
        var plan = new ResolvedPlan(planId, 0, query, List.of(), "preview", scope.stamp());
        for (var availability : Availability.values()) {
            var result = new Result(query.metric(), query, "preview", List.of(),
                    valueFor(action, availability), scope, Instant.now(), true);
            var evidence = new Evidence(previewId.toString(), planId, "lookup", 0, result);
            var document = new Document(2, 1, "0".repeat(64), taskId, 1, "prepare", List.of(planId),
                    List.of(evidence), null, null, List.of());
            var answer = handler.render(document, availability == Availability.UNAVAILABLE
                    ? Template.UNAVAILABLE : Template.EVIDENCE, List.of(plan));
            if (availability == Availability.READY || (action == Action.SCHEDULE && availability != Availability.UNAVAILABLE)) {
                assertThat(answer.text()).contains(approval);
            } else {
                assertThat(answer.text()).doesNotContain(approval);
            }
        }
    }

    private enum Availability { READY, NO_TARGET, NOT_FOUND, UNAVAILABLE }

    private static SemanticQuery queryFor(Action action) {
        return switch (action) {
            case SCHEDULE -> new SemanticQuery.SchedulePreview(1, 9, 0, "알림");
            case GENERATE_REPORT -> new SemanticQuery.ReportGenerationPreview("시험");
            case TERMINATE_STAFF -> new SemanticQuery.StaffTerminationPreview("강사");
            case ENROLL_STUDENT -> new SemanticQuery.ClassEnrollmentPreview("학생", "A반");
            case PUBLISH_ANNOUNCEMENT -> new SemanticQuery.ClassCancellationNoticePreview("A반");
        };
    }

    private static Values valueFor(Action action, Availability available) {
        boolean target = available == Availability.READY;
        boolean notFound = available == Availability.NOT_FOUND;
        var date = LocalDate.of(2026, 12, 2);
        return switch (action) {
            case SCHEDULE -> new Identified("알림", "schedule_preview", List.of());
            case GENERATE_REPORT -> new ReportGenerationPreviewEvidence(notFound ? ReportPreviewOutcome.NOT_FOUND
                    : ReportPreviewOutcome.READY, "시험", 1, target ? new ReportTarget(1, "digest") : null);
            case TERMINATE_STAFF -> new StaffTerminationEvidence(notFound ? StaffTerminationOutcome.NOT_FOUND
                    : StaffTerminationOutcome.READY, "강사", target ? new StaffTerminationTarget(1, 2, 0) : null);
            case ENROLL_STUDENT -> new ClassEnrollmentEvidence(notFound ? ClassEnrollmentOutcome.STUDENT_NOT_FOUND
                    : ClassEnrollmentOutcome.READY, "학생", "A반",
                    target ? new EnrollmentTarget(1, 2, new ClassTarget(3, 0, "A반")) : null);
            case PUBLISH_ANNOUNCEMENT -> new ClassCancellationNoticeEvidence(notFound
                    ? ClassCancellationNoticeOutcome.NOT_FOUND : ClassCancellationNoticeOutcome.READY, "A반", date,
                    target ? new ClassCancellationNoticeTarget(3, "A반", date, "휴강", "안내") : null);
        };
    }
}
