package com.lumie.assignment.adapter.in.internal;

import com.lumie.common.adapter.paging.SpringPaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort;
import com.lumie.assignment.application.port.out.AssignmentRecipientPersistencePort.RecipientSubmissionStatus;
import com.lumie.assignment.application.port.out.AssignmentSubmissionPersistencePort;
import com.lumie.assignment.application.service.AssignmentQueryService;
import com.lumie.assignment.application.service.ChatbotAssignmentQueryService;
import com.lumie.assignment.application.dto.response.AssignmentResponse;
import com.lumie.assignment.api.AssignmentService.ChatbotAssignmentMatches;
import com.lumie.assignment.api.AssignmentService.ChatbotAssignmentDescriptor;
import com.lumie.assignment.api.AssignmentService.ChatbotAssignmentData;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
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
class AssignmentChatbotScopeTest {
    @Mock AssignmentQueryService queries;
    @Mock AssignmentRecipientPersistencePort recipients;
    @Mock AssignmentSubmissionPersistencePort submissions;
    @Mock ClassService classes;
    @Mock ChatbotAssignmentQueryService chatbotQueries;
    @InjectMocks AssignmentServiceAdapter adapter;

    @BeforeEach void setUp() {
        TenantContextHolder.setTenant("tenant-a");
        TenantContextHolder.setTenantId(7L);
    }
    @AfterEach void tearDown() { TenantContextHolder.clear(); }

    @Test void scopedStatisticsIntersectOfficialRecipientsBeforeCountingSubmissions() {
        when(recipients.findChatbotSubmissionStatuses(8L, Set.of(1L, 3L, 4L))).thenReturn(List.of(
                new RecipientSubmissionStatus(1L, true), new RecipientSubmissionStatus(3L, false)));
        var result = adapter.getChatbotSubmissionStats("tenant-a", 8L, List.of(1L, 3L, 4L));
        assertThat(result.recipientCount()).isEqualTo(2);
        assertThat(result.submittedCount()).isEqualTo(1);
        assertThat(result.unsubmittedStudentIds()).containsExactly(3L);
        assertThat(result.recipientStudentIds()).containsExactly(1L, 3L);
    }

    @Test void emptyVisibilityCannotFallBackToWholeAssignment() {
        var result = adapter.getChatbotSubmissionStats("tenant-a", 8L, List.of());
        assertThat(result.recipientCount()).isZero();
        assertThat(result.submittedCount()).isZero();
        assertThat(result.unsubmittedStudentIds()).isEmpty();
        verifyNoInteractions(recipients);
    }

    @Test void ownerStatisticsStillUseTheWholeOfficialRoster() {
        when(recipients.findChatbotSubmissionStatuses(8L, null)).thenReturn(List.of(
                new RecipientSubmissionStatus(1L, true), new RecipientSubmissionStatus(2L, true),
                new RecipientSubmissionStatus(3L, false)));
        var result = adapter.getChatbotSubmissionStats("tenant-a", 8L);
        assertThat(result.recipientCount()).isEqualTo(3);
        assertThat(result.submittedCount()).isEqualTo(2);
        assertThat(result.unsubmittedStudentIds()).containsExactly(3L);
    }

    @Test void officialSubmissionPercentageUsesTheFrozenRecipientPopulation() {
        when(recipients.findChatbotSubmissionStatuses(8L, null)).thenReturn(List.of(
                new RecipientSubmissionStatus(1L, true), new RecipientSubmissionStatus(2L, true),
                new RecipientSubmissionStatus(3L, true), new RecipientSubmissionStatus(4L, false)));
        var result=adapter.getChatbotSubmissionSummary("tenant-a",8L,null);
        assertThat(result.recipientCount()).isEqualTo(4);
        assertThat(result.submittedCount()).isEqualTo(3);
        assertThat(result.percentage()).isEqualTo(75);
        verifyNoInteractions(classes,queries);
    }
    @Test void noRecipientsHasNoSubmissionPercentage() {
        when(recipients.findChatbotSubmissionStatuses(8L, null)).thenReturn(List.of());
        var result=adapter.getChatbotSubmissionSummary("tenant-a",8L,null);
        assertThat(result.recipientCount()).isZero();
        assertThat(result.percentage()).isNull();
    }

    @Test void coveredEmptyRosterIsDistinctFromUnavailableHistory() {
        var asOf = Instant.parse("2026-11-25T10:15:00Z");
        when(recipients.findChatbotSubmissionHistory(8L, asOf, Set.of())).thenReturn(Optional.of(List.of()));
        when(recipients.findChatbotSubmissionHistory(8L, asOf, null)).thenReturn(Optional.empty());

        assertThat(adapter.getChatbotSubmissionHistory("tenant-a", 8L, asOf, List.of()))
                .hasValueSatisfying(summary -> {
                    assertThat(summary.recipientCount()).isZero();
                    assertThat(summary.percentage()).isNull();
                });
        assertThat(adapter.getChatbotSubmissionHistory("tenant-a", 8L, asOf, null)).isEmpty();
    }

    @Test void wrongTenantSlugCannotReuseCurrentTenantId() {
        var result = adapter.getChatbotSubmissionStats("other-tenant", 8L);
        assertThat(result.recipientCount()).isZero();
        assertThat(adapter.getChatbotSubmissionHistory("other-tenant", 8L, Instant.EPOCH, null)).isEmpty();
        assertThat(adapter.getChatbotSubmissionScore("other-tenant", 8L, 1L)).isEmpty();
        verifyNoInteractions(recipients, submissions);
    }

    @Test
    void legacyKeywordSearchDoesNotInventClassesOrAssignmentTitles() {
        var match = mock(AssignmentResponse.class);
        when(match.id()).thenReturn(11L);
        when(match.examName()).thenReturn("Algebra 1");
        var unrelated = mock(AssignmentResponse.class);
        when(unrelated.examName()).thenReturn("Geometry");
        var unnamed = mock(AssignmentResponse.class);
        when(classes.getClass("tenant-a", 4L)).thenReturn(Optional.empty());
        when(classes.getClass("tenant-a", 3L)).thenReturn(Optional.of(new ClassService.ClassData(3L, "A반", 7L,
                2L, null, null)));
        when(queries.getAssignmentsByClass(3L, SpringPaging.from(PageRequest.of(0, 50))))
                .thenReturn(SpringPaging.from(new PageImpl<>(List.of(unnamed, unrelated, match))));
        assertThat(adapter.searchChatbotAssignments("tenant-a", List.of(4L, 3L), " ALGEBRA ", 0, 1))
                .containsExactly(new ChatbotAssignmentData(11L, "Algebra 1", 3L, "A반"));
        assertThat(adapter.searchChatbotAssignments("tenant-a", List.of(3L), null, 0, 2))
                .extracting(ChatbotAssignmentData::name).containsExactly("Geometry", "Algebra 1");
    }

    @Test
    void invalidSearchBoundsAndMissingTenantIdCannotBroadenAssignmentReads() {
        assertThatThrownBy(() -> adapter.searchChatbotAssignments("tenant-a", null, "", 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.searchChatbotAssignments("tenant-a",
                java.util.Collections.nCopies(51, 3L), "", 0, 1)).isInstanceOf(IllegalArgumentException.class);
        for (int[] bounds : List.of(new int[]{-1, 1}, new int[]{0, 0}, new int[]{0, 51})) {
            assertThatThrownBy(() -> adapter.searchChatbotAssignments("tenant-a", List.of(3L), "", bounds[0], bounds[1]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        TenantContextHolder.clear();
        TenantContextHolder.setTenant("tenant-a");
        assertThat(adapter.hasChatbotAssignment("tenant-a", 11)).isFalse();
        verifyNoInteractions(queries, classes, recipients);
    }

    @Test
    void canonicalMetadataUsesTheReadOnlyProjectionWithTheSameRosterConstraints() {
        var ids = List.of(3L);
        var students = List.of(21L);
        var projection = new ChatbotAssignmentDescriptor(11L, "과제", ids, Instant.EPOCH.toString(), null);
        var matches = new ChatbotAssignmentMatches(List.of(projection), 1, true);
        when(chatbotQueries.findExact("과제", ids, students)).thenReturn(matches);
        when(chatbotQueries.get(11L, ids, students)).thenReturn(Optional.of(projection));
        assertThat(adapter.findExactChatbotAssignments("tenant-a", "과제", ids, students)).isEqualTo(matches);
        assertThat(adapter.getChatbotAssignment("tenant-a", 11L, ids, students)).contains(projection);
        verifyNoInteractions(queries);
    }
}
