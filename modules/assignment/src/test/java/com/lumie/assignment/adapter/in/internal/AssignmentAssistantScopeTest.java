package com.lumie.assignment.adapter.in.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort;
import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort.RecipientSubmissionStatus;
import com.lumie.assignment.application.port.out.AssignmentSubmissionPersistencePort;
import com.lumie.assignment.application.service.AssignmentQueryService;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AssignmentAssistantScopeTest {
    @Mock AssignmentQueryService queries;
    @Mock AssignmentRecipientPersistencePort recipients;
    @Mock AssignmentSubmissionPersistencePort submissions;
    @Mock ClassService classes;
    @InjectMocks AssignmentServiceAdapter adapter;

    @BeforeEach void setUp() {
        TenantContextHolder.setTenant("tenant-a");
        TenantContextHolder.setTenantId(7L);
    }
    @AfterEach void tearDown() { TenantContextHolder.clear(); }

    @Test void scopedStatisticsIntersectOfficialRecipientsBeforeCountingSubmissions() {
        when(recipients.findAssistantSubmissionStatuses(8L, Set.of(1L, 3L, 4L))).thenReturn(List.of(
                new RecipientSubmissionStatus(1L, true), new RecipientSubmissionStatus(3L, false)));
        var result = adapter.getAssistantSubmissionStats("tenant-a", 8L, List.of(1L, 3L, 4L));
        assertThat(result.recipientCount()).isEqualTo(2);
        assertThat(result.submittedCount()).isEqualTo(1);
        assertThat(result.unsubmittedStudentIds()).containsExactly(3L);
        assertThat(result.recipientStudentIds()).containsExactly(1L, 3L);
    }

    @Test void emptyVisibilityCannotFallBackToWholeAssignment() {
        var result = adapter.getAssistantSubmissionStats("tenant-a", 8L, List.of());
        assertThat(result.recipientCount()).isZero();
        assertThat(result.submittedCount()).isZero();
        assertThat(result.unsubmittedStudentIds()).isEmpty();
        verifyNoInteractions(recipients);
    }

    @Test void ownerStatisticsStillUseTheWholeOfficialRoster() {
        when(recipients.findAssistantSubmissionStatuses(8L, null)).thenReturn(List.of(
                new RecipientSubmissionStatus(1L, true), new RecipientSubmissionStatus(2L, true),
                new RecipientSubmissionStatus(3L, false)));
        var result = adapter.getAssistantSubmissionStats("tenant-a", 8L);
        assertThat(result.recipientCount()).isEqualTo(3);
        assertThat(result.submittedCount()).isEqualTo(2);
        assertThat(result.unsubmittedStudentIds()).containsExactly(3L);
    }

    @Test void officialSubmissionPercentageUsesTheFrozenRecipientPopulation() {
        when(recipients.findAssistantSubmissionStatuses(8L, null)).thenReturn(List.of(
                new RecipientSubmissionStatus(1L, true), new RecipientSubmissionStatus(2L, true),
                new RecipientSubmissionStatus(3L, true), new RecipientSubmissionStatus(4L, false)));
        var result=adapter.getAssistantSubmissionSummary("tenant-a",8L,null);
        assertThat(result.recipientCount()).isEqualTo(4);
        assertThat(result.submittedCount()).isEqualTo(3);
        assertThat(result.percentage()).isEqualTo(75);
        verifyNoInteractions(classes,queries);
    }
    @Test void noRecipientsHasNoSubmissionPercentage() {
        when(recipients.findAssistantSubmissionStatuses(8L, null)).thenReturn(List.of());
        var result=adapter.getAssistantSubmissionSummary("tenant-a",8L,null);
        assertThat(result.recipientCount()).isZero();
        assertThat(result.percentage()).isNull();
    }

    @Test void coveredEmptyRosterIsDistinctFromUnavailableHistory() {
        var asOf = Instant.parse("2026-11-25T10:15:00Z");
        when(recipients.findAssistantSubmissionHistory(8L, asOf, Set.of())).thenReturn(Optional.of(List.of()));
        when(recipients.findAssistantSubmissionHistory(8L, asOf, null)).thenReturn(Optional.empty());

        assertThat(adapter.getAssistantSubmissionHistory("tenant-a", 8L, asOf, List.of()))
                .hasValueSatisfying(summary -> {
                    assertThat(summary.recipientCount()).isZero();
                    assertThat(summary.percentage()).isNull();
                });
        assertThat(adapter.getAssistantSubmissionHistory("tenant-a", 8L, asOf, null)).isEmpty();
    }

    @Test void wrongTenantSlugCannotReuseCurrentTenantId() {
        var result = adapter.getAssistantSubmissionStats("other-tenant", 8L);
        assertThat(result.recipientCount()).isZero();
        assertThat(adapter.getAssistantSubmissionHistory("other-tenant", 8L, Instant.EPOCH, null)).isEmpty();
        assertThat(adapter.getAssistantSubmissionScore("other-tenant", 8L, 1L)).isEmpty();
        verifyNoInteractions(recipients, submissions);
    }
}
