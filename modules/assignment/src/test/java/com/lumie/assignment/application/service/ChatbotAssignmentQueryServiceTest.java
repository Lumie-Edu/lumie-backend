package com.lumie.assignment.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.lumie.assignment.application.port.out.*;
import com.lumie.assignment.domain.entity.Assignment;
import com.lumie.exam.api.ExamService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

class ChatbotAssignmentQueryServiceTest {
    private final AssignmentPersistencePort assignments=mock(AssignmentPersistencePort.class);
    private final AssignmentAudienceReadPort audience=mock(AssignmentAudienceReadPort.class);
    private final AssignmentRecipientPersistencePort recipients=mock(AssignmentRecipientPersistencePort.class);
    private final ExamService exams=mock(ExamService.class);
    private final ChatbotAssignmentQueryService service=new ChatbotAssignmentQueryService(assignments,audience,recipients,exams);
    @BeforeEach void context() { com.lumie.common.tenant.TenantContextHolder.setTenant("synthetic-a"); }
    @AfterEach void clear() { com.lumie.common.tenant.TenantContextHolder.clear(); }
    private Assignment assignment() {
        var row=Assignment.create(Instant.now().minusSeconds(60),100,List.of());
        ReflectionTestUtils.setField(row,"id",601L);ReflectionTestUtils.setField(row,"linkedExamId",501L);
        return row;
    }
    @Test void noPermissionScopeProducesNoMetadataLookup() {
        assertThat(service.findExact("과제",List.of(),List.of()).assignments()).isEmpty();
        assertThat(service.get(601L,List.of(),List.of())).isEmpty();
        verifyNoInteractions(assignments,audience,recipients,exams);
    }
    @Test void excessiveExamNameMatchesCannotPretendThatNoAssignmentExists() {
        when(exams.findExactChatbotAssignmentExams("synthetic-a","과제")).thenReturn(new ExamService.ChatbotExamMatches(List.of(),30));
        com.lumie.common.tenant.TenantContextHolder.setTenant("synthetic-a");
        try { assertThat(service.findExact("과제",null,null).complete()).isFalse(); }
        finally { com.lumie.common.tenant.TenantContextHolder.clear(); }
        verifyNoInteractions(assignments);
    }
    @Test void metadataPermissionUsesTargetsOrHistoricalRecipientsRatherThanCurrentRosterSize() {
        when(assignments.findById(601L)).thenReturn(Optional.of(assignment()));
        when(audience.findByAssignmentId(601L)).thenReturn(new AssignmentAudienceReadPort.Targets(List.of(301L),List.of()));
        when(exams.getChatbotAssignmentExam(any(),eq(501L))).thenReturn(Optional.of(new ExamService.ChatbotExamDescriptor(501L,"과제","GRADED",null)));
        assertThat(service.get(601L,List.of(301L),List.of())).isPresent();
        verifyNoInteractions(recipients);
    }

    static Stream<Arguments> permissionScopes() {
        return Stream.of(
                Arguments.of("unrestricted", null, null, true, false),
                Arguments.of("empty students are restricted", null, List.of(), false, false),
                Arguments.of("empty classes are restricted", List.of(), null, false, false),
                Arguments.of("unassigned class and no students", List.of(999L), List.of(), false, false),
                Arguments.of("assigned class", List.of(301L), null, true, false),
                Arguments.of("visible original recipient", null, List.of(101L), true, true),
                Arguments.of("recipient allowed without class", List.of(999L), List.of(101L), true, true),
                Arguments.of("neither class nor recipient", List.of(999L), List.of(9999L), false, true),
                Arguments.of("empty classes with visible recipient", List.of(), List.of(101L), true, true));
    }

    @ParameterizedTest(name="{0}")
    @MethodSource("permissionScopes")
    void metadataRequiresAnAllowedClassOrOriginalRecipient(String label,List<Long> allowedClasses,List<Long> visibleStudents,
            boolean expected,boolean inspectRecipients) {
        when(assignments.findById(601L)).thenReturn(Optional.of(assignment()));
        when(audience.findByAssignmentId(601L)).thenReturn(new AssignmentAudienceReadPort.Targets(List.of(301L),List.of()));
        if (inspectRecipients) when(recipients.findStudentIdsByAssignmentId(601L)).thenReturn(List.of(101L));
        if (expected) when(exams.getChatbotAssignmentExam("synthetic-a",501L))
                .thenReturn(Optional.of(new ExamService.ChatbotExamDescriptor(501L,"과제","GRADED",null)));
        assertThat(service.get(601L,allowedClasses,visibleStudents).isPresent()).isEqualTo(expected);
        if (inspectRecipients) verify(recipients).findStudentIdsByAssignmentId(601L);
        else verifyNoInteractions(recipients);
        if (!expected) verifyNoInteractions(exams);
    }

    @Test void metadataDisappearsWhenItsLinkedExamNoLongerExists() {
        when(assignments.findById(601L)).thenReturn(Optional.of(assignment()));
        when(audience.findByAssignmentId(601L)).thenReturn(new AssignmentAudienceReadPort.Targets(List.of(301L),List.of()));
        when(exams.getChatbotAssignmentExam("synthetic-a",501L)).thenReturn(Optional.empty());
        assertThat(service.get(601L,null,null)).isEmpty();
        verifyNoInteractions(recipients);
    }

    @Test
    void aCompleteExactNameSearchUsesTheTitleFromTheMatchedExam() {
        var match = new ExamService.ChatbotExamDescriptor(501L, "과제", "GRADED", null);
        when(exams.findExactChatbotAssignmentExams("synthetic-a", "과제"))
                .thenReturn(new ExamService.ChatbotExamMatches(List.of(match), 1));
        when(assignments.findByLinkedExamIdIn(List.of(501L))).thenReturn(List.of(assignment()));
        when(audience.findByAssignmentId(601L)).thenReturn(new AssignmentAudienceReadPort.Targets(List.of(301L), List.of()));
        var result = service.findExact("  과제  ", null, null);
        assertThat(result.complete()).isTrue();
        assertThat(result.assignments()).extracting(row -> row.name()).containsExactly("과제");
        verify(exams, never()).getChatbotAssignmentExam(any(), anyLong());
    }

    @Test
    void validatesNamesAndDistinguishesEmptyMatchesFromIncompleteExamPages() {
        for (String name : new String[]{null, " ", "x".repeat(201)}) {
            assertThatThrownBy(() -> service.findExact(name, null, null))
                    .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        }
        when(exams.findExactChatbotAssignmentExams("synthetic-a", "과제"))
                .thenReturn(new ExamService.ChatbotExamMatches(List.of(), 1), new ExamService.ChatbotExamMatches(List.of(), 0));
        assertThat(service.findExact("과제", null, null).complete()).isFalse();
        var empty = service.findExact("과제", null, null);
        assertThat(empty.complete()).isTrue();
        assertThat(empty.assignments()).isEmpty();
        verifyNoInteractions(assignments, audience, recipients);
    }
}
