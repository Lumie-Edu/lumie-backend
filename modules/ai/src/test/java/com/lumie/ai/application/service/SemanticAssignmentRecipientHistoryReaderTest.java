package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticAssignmentRecipientHistoryReader;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentRecipientHistory;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.api.AssignmentService.RecipientContext;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.MembershipState;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import com.lumie.exam.api.ExamAssistantService.ExamReference;
import com.lumie.student.api.StudentService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SemanticAssignmentRecipientHistoryReaderTest {
    @Test
    void preservesTheSavedRecipientAndVerifiesRatherThanAssumesWithdrawal() {
        var exams = mock(ExamAssistantService.class);
        var accounts = mock(AuthService.class);
        var assignments = mock(AssignmentService.class);
        var classes = mock(ClassService.class);
        var students = mock(StudentService.class);
        var reader = new SemanticAssignmentRecipientHistoryReader(exams, accounts, assignments, classes, students);
        var scope = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
        var query = new AssignmentRecipientHistory("A1", "S4");
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(),
                "assignment_recipient_history", scope.stamp());
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(exams.findPurposeExams("A1", ExamPurpose.ASSIGNMENT)).thenReturn(
                List.of(new ExamReference(11L, "A1", ExamPurpose.ASSIGNMENT)));
        when(accounts.findAccountIdsByDisplayName("S4", 1001)).thenReturn(List.of(21L));
        when(students.findStudentIdsByAccountIds(List.of(21L), 2)).thenReturn(List.of(31L));
        when(assignments.recipientContextForExam(11L, 31L)).thenReturn(
                Optional.of(new RecipientContext(true, List.of(51L))));
        when(classes.assistantMembershipState(31L, List.of(51L)))
                .thenReturn(MembershipState.CURRENT, MembershipState.WITHDRAWN);

        assertThat(reader.render(reader.read(plan, scope)))
                .contains("명단에 남아 있습니다", "현재 수강 중").doesNotContain("퇴반한 기록");
        assertThat(reader.render(reader.read(plan, scope)))
                .contains("명단에 남아 있습니다", "퇴반한 기록이 확인됩니다");
    }
}
