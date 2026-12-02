package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.classroom.api.ClassEnrollmentApprovalService.ClassTarget;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SemanticEvidenceProjectionTest {
    @Test
    void reportEvidenceForTheModelLeavesApprovalAuthorityOnTheServer() {
        var target = new ReportTarget(42, "private-student-digest");
        var stored = new ReportGenerationPreviewEvidence(ReportPreviewOutcome.READY, "시험", 2, target);
        var model = new ObjectMapper().valueToTree(SemanticEvidenceProjection.forModel(stored));

        assertThat(model.path("studentCount").asInt()).isEqualTo(2);
        assertThat(model.has("target")).isFalse();
        assertThat(model.toString()).doesNotContain("private-student-digest");
        assertThat(stored.target()).isEqualTo(target);
    }

    static Stream<Class<?>> ordinaryEvidenceTypes() {
        var approvals = Set.of(ClassEnrollmentEvidence.class, ClassCancellationNoticeEvidence.class,
                ReportGenerationPreviewEvidence.class, StaffTerminationEvidence.class);
        return Arrays.stream(Values.class.getPermittedSubclasses()).filter(type -> !approvals.contains(type));
    }

    @ParameterizedTest
    @MethodSource("ordinaryEvidenceTypes")
    void forwardsOrdinaryFactsWithoutChangingTheirType(Class<? extends Values> type) {
        Values facts = mock(type);
        assertThat(SemanticEvidenceProjection.forModel(facts)).isSameAs(facts);
    }

    @Test
    void removesCanonicalTargetsFromTheOtherApprovalTypes() {
        var date = LocalDate.of(2026, 12, 2);
        var cancellation = new ClassCancellationNoticeEvidence(ClassCancellationNoticeOutcome.READY, "A", date,
                new ClassCancellationNoticeTarget(1, "A", date, "제목", "초안"));
        var enrollment = new ClassEnrollmentEvidence(ClassEnrollmentOutcome.READY, "학생", "A",
                new EnrollmentTarget(1, 2, new ClassTarget(3, 0, "A")));
        var termination = new StaffTerminationEvidence(StaffTerminationOutcome.READY, "강사",
                new StaffTerminationTarget(1, 2, 0));

        assertThat(SemanticEvidenceProjection.forModel(cancellation))
                .isEqualTo(new ClassCancellationNoticeEvidence(cancellation.outcome(), "A", date, null));
        assertThat(SemanticEvidenceProjection.forModel(enrollment))
                .isEqualTo(new ClassEnrollmentEvidence(enrollment.outcome(), "학생", "A", null));
        assertThat(SemanticEvidenceProjection.forModel(termination))
                .isEqualTo(new StaffTerminationEvidence(termination.outcome(), "강사", null));
    }
}
